package com.omrscanner.app.ui.scan

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.omrscanner.app.omr.SheetLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * What the scanner is doing, as the frame over the camera shows it. Each state has its own colours, so the
 * colour says something: a two-tone gradient, [from] at a corner's bend and [to] at its arms' ends. [dot]: the
 * status pill's dot.
 */
enum class ScanPhase(val from: Color, val to: Color) {
    /** No sheet in view: the corners wait at the guide. */
    LOOKING(Color(0xFFFFFFFF), Color(0x99FFFFFF)),
    /** All four corner squares found: the corners sit on them, sky blue, while the sheet is held still. */
    FOUND(Color(0xFF7DD3FC), Color(0xFF38BDF8)),
    /** Too steep, or a sheet the reader turned down: the status says why. */
    PROBLEM(Color(0xFFFDBA74), Color(0xFFF97316)),
    /** Violet, the whole screen: the same sheet scanned again. Not saved again, or held to replace the earlier scan. */
    AGAIN(Color(0xFFC4B5FD), Color(0xFF8B5CF6)),
    /** Red, the whole screen: something on the sheet to put right (its roll, its set, a question with two answers), below. */
    FIX(Color(0xFFFCA5A5), Color(0xFFEF4444)),
    /** Emerald: read and saved, on to the next sheet. */
    READ(Color(0xFF6EE7B7), Color(0xFF10B981));

    val dot: Color get() = if (this == LOOKING) Color(0xE6FFFFFF) else to
}

/** A sheet just read, which the frame marks once: [Kind.SAVED], or [Kind.AGAIN] (scanned already). [id] tells one from the next. */
data class ScanPulse(val id: Int, val kind: Kind) {
    enum class Kind { SAVED, AGAIN }
}

// ── where the corners go ─────────────────────────────────────

/** Sheet units between the corner squares' centres across the sheet ([SheetLayout.markerCenters]: 50 to 950). */
private const val ACROSS = 900f
/** From a corner square's centre to the frame's corner, along each edge: the square's half (20), and 10 more. */
private const val OUT = 30f
/** The frame's arms along the sheet's edges, in sheet units. */
private const val ARM = 100f

/**
 * Held sideways: the room the overlay's title and status take above the guide (120 dp, and a gap), and the
 * shutter's column beside it (see [ScanOverlay]).
 */
val SideTop = 128.dp
val SideColumn = 112.dp

/** One corner of the frame, in screen pixels: where its L bends, and how long its two arms are. */
data class Bracket(val at: Offset, val arm: Float)

/** [v] turned [degrees] clockwise on the screen (y down); [degrees] is a quarter turn or none. */
fun turnBy(v: Offset, degrees: Int): Offset = when ((degrees % 360 + 360) % 360) {
    90 -> Offset(-v.y, v.x)
    180 -> Offset(-v.x, -v.y)
    270 -> Offset(v.y, -v.x)
    else -> v
}

/** The teacher's down on the screen when the overlay is turned [turn] degrees (see [turned]). */
fun userDown(turn: Int) = turnBy(Offset(0f, 1f), turn)

/** The camera frame's [points] (frame [fw] × [fh]) on a screen [sw] × [sh] that the frame fills, as PreviewView's FILL_CENTER does. */
fun frameToScreen(points: List<Offset>, fw: Int, fh: Int, sw: Float, sh: Float): List<Offset> {
    val s = maxOf(sw / fw, sh / fh)
    val dx = (sw - fw * s) / 2; val dy = (sh - fh * s) / 2
    return points.map { Offset(it.x * s + dx, it.y * s + dy) }
}

/**
 * At corner square [i] of [centers] (the sheet's TL, TR, BR, BL on the screen; [aspect]: the frame they make,
 * height over width): one sheet unit, in pixels, along the edge to the next corner, and along the edge to the previous.
 */
internal fun unitsAt(centers: List<Offset>, aspect: Float, i: Int): Pair<Offset, Offset> {
    val down = ACROSS * aspect
    // TL→TR and BR→BL run across the sheet; TR→BR and BL→TL down it
    val toNext = if (i % 2 == 0) ACROSS else down
    val toPrev = if (i % 2 == 0) down else ACROSS
    val p = centers[i]
    return (centers[(i + 1) % 4] - p) / toNext to (centers[(i + 3) % 4] - p) / toPrev
}

/**
 * The frame's corners on a sheet: round each corner square (centres [centers], the sheet's TL, TR, BR, BL), an
 * L 10 units out from the square with its arms along the sheet's edges, 100 units long but kept between [minArm]
 * and [maxArm] pixels, so they show on a far-off sheet and don't swamp a near one.
 */
fun bracketsOnSheet(centers: List<Offset>, aspect: Float, minArm: Float, maxArm: Float): List<Bracket> = centers.indices.map { i ->
    val (a, b) = unitsAt(centers, aspect, i)
    Bracket(centers[i] - a * OUT - b * OUT, ((a.getDistance() + b.getDistance()) / 2 * ARM).coerceIn(minArm, maxArm))
}

/** A corner square's side on the screen, in pixels: the four's average. */
fun squareSide(centers: List<Offset>, aspect: Float): Float = centers.indices.sumOf { i ->
    unitsAt(centers, aspect, i).let { (a, b) -> ((a.getDistance() + b.getDistance()) / 2).toDouble() }
}.toFloat() / 4 * SheetLayout.MARKER

/**
 * Where the frame waits for a sheet: the guide's corners on the screen, in pixels, clockwise from its top-left
 * as the teacher sees it. [area]: the screen less the system bars; [turn]: the overlay's turn (see [turned]);
 * [aspect]: the sheet's corner squares' frame, height over width. Upright, it's 80% of the width and at most
 * 60% of the height, a little above the middle; held sideways, below the title and status and beside the
 * shutter, as tall as there's room for.
 */
fun guideOnScreen(area: Rect, turn: Int, aspect: Float, density: Float): List<Offset> {
    val quarter = turn % 180 != 0
    // the overlay as it's laid out, before it's turned
    val w = if (quarter) area.height else area.width
    val h = if (quarter) area.width else area.height
    val wide = w > h
    val top = if (wide) SideTop.value * density else 0f
    val right = if (wide) w - SideColumn.value * density else w
    val bottom = if (wide) h - 12 * density else h
    val rh = bottom - top
    var gw = right * 0.8f
    var gh = gw * aspect
    val share = if (wide) 1f else 0.6f
    if (gh > rh * share) { gh = rh * share; gw = gh / aspect }
    val cx = right / 2; val cy = top + rh / 2 - if (wide) 0f else 20 * density
    val corners = listOf(Offset(cx - gw / 2, cy - gh / 2), Offset(cx + gw / 2, cy - gh / 2), Offset(cx + gw / 2, cy + gh / 2), Offset(cx - gw / 2, cy + gh / 2))
    // turned about its middle into the area, as Modifier.turned places the overlay
    val mid = Offset(w / 2, h / 2)
    return corners.map { area.center + turnBy(it - mid, turn) }
}

/** [target] taken round (a cyclic shift) to lie nearest [current]: the frame's corners keep their places and never cross over. */
fun <T> matchOrder(current: List<Offset>, target: List<T>, at: (T) -> Offset): List<T> {
    val n = target.size
    val k = (0 until n).minBy { k -> current.indices.sumOf { i -> (current[i] - at(target[(i + k) % n])).getDistanceSquared().toDouble() } }
    return List(n) { target[(it + k) % n] }
}

// ── one moment of it, drawn ──────────────────────────────────

/** The badge over a sheet just read: what it says, its size (1 full), how much of its mark is drawn (0 to 1), and its opacity. */
data class Badge(val kind: ScanPulse.Kind, val scale: Float, val tick: Float, val alpha: Float)

/**
 * One moment of the frame, in screen pixels: the four corners (clockwise) and their arms, their colours, and
 * what goes with them. [drawScanFrame] draws it with no state of its own, so a test can draw any moment.
 */
data class FrameLook(
    val corners: List<Offset>,
    val arms: List<Float>,
    val from: Color,
    val to: Color,
    /** The corners' opacity: they breathe while looking. */
    val alpha: Float = 1f,
    /** The corners' line, in dp: it swells for a moment on a read. */
    val stroke: Float = 5f,
    /** The faint line joining the corners round the sheet, 0 (none) to 1. */
    val outline: Float = 0f,
    /** How far each side is traced from its two corners to its middle, 0 to 1: the hold-still progress. */
    val trace: Float = 0f,
    /** The sheet's tint. */
    val fill: Float = 0f,
    /** Where the band of light sweeping down the guide is, 0 (top) to 1, as the teacher sees it; null for none. */
    val sweep: Float? = null,
    /** The teacher's down on the screen (see [userDown]). */
    val down: Offset = Offset(0f, 1f),
    /** Rings closing in on the corner squares as the corners land on them, 0 to 1; null for none. */
    val rings: Float? = null,
    /** The corner squares' centres and side, for the rings. */
    val squares: List<Offset> = emptyList(),
    val square: Float = 0f,
    val badge: Badge? = null,
    /** The overlay's turn: the badge is drawn upright for the teacher. */
    val turn: Int = 0,
    /** All of it moved by this much: the shake. */
    val shift: Offset = Offset.Zero,
)

private fun Path.move(p: Offset) = moveTo(p.x, p.y)
private fun Path.line(p: Offset) = lineTo(p.x, p.y)

/** A line that shows on white paper and on a dark desk alike: a soft glow, a thin dark edge, then the colour. */
private fun DrawScope.layered(path: Path, brush: Brush, glow: Color?, width: Float, alpha: Float) {
    val dp = 1.dp.toPx()
    fun stroke(w: Float) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (glow != null) drawPath(path, glow, alpha = 0.22f * alpha, style = stroke(width + 8 * dp))
    drawPath(path, Color.Black, alpha = 0.32f * alpha, style = stroke(width + 3 * dp))
    drawPath(path, brush, alpha = alpha, style = stroke(width))
}

/** The polyline [pts], drawn [t] of its length (0 to 1). */
private fun partial(pts: List<Offset>, t: Float): Path {
    val lens = pts.zipWithNext { a, b -> (b - a).getDistance() }
    var left = lens.sum() * t.coerceIn(0f, 1f)
    val path = Path().apply { move(pts[0]) }
    for (i in lens.indices) {
        if (left <= 0f) break
        path.line(pts[i] + (pts[i + 1] - pts[i]) * (left / lens[i]).coerceAtMost(1f))
        left -= lens[i]
    }
    return path
}

/** One moment of the scan frame (see [FrameLook]). */
fun DrawScope.drawScanFrame(l: FrameLook) = translate(l.shift.x, l.shift.y) {
    val c = l.corners
    val dp = 1.dp.toPx()
    val quad = Path().apply { move(c[0]); for (i in 1..3) line(c[i]); close() }
    val mid = Offset(c.sumOf { it.x.toDouble() }.toFloat() / 4, c.sumOf { it.y.toDouble() }.toFloat() / 4)

    if (l.fill > 0f) drawPath(quad, l.to, alpha = l.fill.coerceAtMost(1f))

    l.sweep?.let { t ->
        // a line of light moving down the guide as the teacher sees it, a faint trail behind, fading in and out at the ends
        val along = c.map { it.x * l.down.x + it.y * l.down.y }
        val top = along.min(); val span = along.max() - top
        val o = mid + l.down * (top + span * t - (mid.x * l.down.x + mid.y * l.down.y))
        val fade = sin(PI * t).toFloat()
        val across = Offset(-l.down.y, l.down.x) * (size.width + size.height)
        val tail = o - l.down * (span * 0.16f)
        val ends = listOf(tail + across, tail - across, o + across, o - across)
        clipPath(quad) {
            drawRect(
                Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.18f * fade)), start = tail, end = o),
                topLeft = Offset(ends.minOf { it.x }, ends.minOf { it.y }),
                size = Size(ends.maxOf { it.x } - ends.minOf { it.x }, ends.maxOf { it.y } - ends.minOf { it.y }),
            )
            drawLine(Color.White, o - across, o + across, strokeWidth = 2 * dp, alpha = 0.75f * fade)
        }
    }

    // round the sheet, the colours go round too
    val round = Brush.sweepGradient(listOf(l.from, l.to, l.from), center = mid)
    if (l.outline > 0f) layered(quad, round, null, 1.5f * dp, l.outline * 0.55f * l.alpha)
    if (l.trace > 0f) {
        // each side traced from the ends of its two corners' arms towards its middle
        val traced = Path()
        for (i in 0..3) {
            val p = c[i]; val q = c[(i + 1) % 4]
            val len = (q - p).getDistance()
            if (len < 1f) continue
            val dir = (q - p) / len
            val half = len / 2
            val a0 = minOf(l.arms[i], half); val a1 = minOf(l.arms[(i + 1) % 4], half)
            traced.move(p + dir * a0); traced.line(p + dir * (a0 + (half - a0) * l.trace))
            traced.move(q - dir * a1); traced.line(q - dir * (a1 + (half - a1) * l.trace))
        }
        layered(traced, round, l.to, 3f * dp, l.alpha)
    }

    for (i in 0..3) {
        val p = c[i]
        fun toward(q: Offset) = (q - p).let { it / it.getDistance().coerceAtLeast(1f) }
        val a = p + toward(c[(i + 3) % 4]) * l.arms[i]
        val b = p + toward(c[(i + 1) % 4]) * l.arms[i]
        val corner = Path().apply { move(a); line(p); line(b) }
        layered(corner, Brush.linearGradient(listOf(l.from, l.to), start = p, end = (a + b) / 2f), l.to, l.stroke * dp, l.alpha)
    }

    l.rings?.let { t ->
        val r = l.square * (0.75f + 2.2f * (1 - t))
        val alpha = 0.85f * (1 - t * t)
        l.squares.forEach { s ->
            drawCircle(Color.Black, r, s, alpha = 0.3f * alpha, style = Stroke(4.5f * dp))
            drawCircle(l.from, r, s, alpha = alpha, style = Stroke(2.5f * dp))
        }
    }

    l.badge?.let { drawBadge(it, mid, l.turn) }
}

/**
 * The whole screen washed with [color], [level] 0 to 1: a glow in from every edge over a light tint, so a
 * glance tells the teacher how the sheet went, even with the panel open over it.
 */
fun DrawScope.drawScreenWash(color: Color, level: Float) {
    val a = level.coerceIn(0f, 1f)
    if (a <= 0f) return
    val w = size.width; val h = size.height
    val depth = minOf(w, h) * 0.3f
    val edge = color.copy(alpha = 0.6f * a)
    drawRect(color, alpha = 0.14f * a)
    drawRect(Brush.verticalGradient(listOf(edge, Color.Transparent), 0f, depth), Offset.Zero, Size(w, depth))
    drawRect(Brush.verticalGradient(listOf(Color.Transparent, edge), h - depth, h), Offset(0f, h - depth), Size(w, depth))
    drawRect(Brush.horizontalGradient(listOf(edge, Color.Transparent), 0f, depth), Offset.Zero, Size(depth, h))
    drawRect(Brush.horizontalGradient(listOf(Color.Transparent, edge), w - depth, w), Offset(w - depth, 0f), Size(depth, h))
}

/** A badge at [at]: a check drawing itself on emerald (saved), or a round arrow on violet (scanned already). Upright for the teacher. */
private fun DrawScope.drawBadge(b: Badge, at: Offset, turn: Int) {
    if (b.alpha <= 0f || b.scale <= 0f) return
    val dp = 1.dp.toPx()
    val r = 28 * dp * b.scale
    val (light, deep) = if (b.kind == ScanPulse.Kind.SAVED) Color(0xFF10B981) to Color(0xFF047857) else Color(0xFF8B5CF6) to Color(0xFF6D28D9)
    val line = Stroke(5f * dp * b.scale, cap = StrokeCap.Round, join = StrokeJoin.Round)
    rotate(turn.toFloat(), pivot = at) {
        drawCircle(Color.Black, r + 3 * dp, at + Offset(0f, 2 * dp), alpha = 0.25f * b.alpha)
        drawCircle(Brush.linearGradient(listOf(light, deep), start = at - Offset(0f, r), end = at + Offset(0f, r)), r, at, alpha = b.alpha)
        drawCircle(Color.White, r, at, alpha = 0.9f * b.alpha, style = Stroke(2.5f * dp))
        when (b.kind) {
            ScanPulse.Kind.SAVED -> {
                val pts = listOf(Offset(-0.40f, 0.02f), Offset(-0.12f, 0.30f), Offset(0.42f, -0.28f)).map { at + it * r }
                drawPath(partial(pts, b.tick), Color.White, alpha = b.alpha, style = line)
            }
            ScanPulse.Kind.AGAIN -> {
                val rr = r * 0.46f
                val start = -70f; val sweep = 290f * b.tick
                drawArc(Color.White, start, sweep, false, topLeft = at - Offset(rr, rr), size = Size(rr * 2, rr * 2), alpha = b.alpha, style = line)
                if (b.tick > 0.85f) {
                    // the arrowhead, pointing on round the circle
                    val end = Math.toRadians((start + sweep).toDouble())
                    val radial = Offset(cos(end).toFloat(), sin(end).toFloat())
                    val tip = at + radial * rr
                    val back = Offset(-radial.y, radial.x) * (-0.42f * rr)
                    val head = Path().apply { move(tip + back + radial * (0.36f * rr)); line(tip); line(tip + back - radial * (0.36f * rr)) }
                    drawPath(head, Color.White, alpha = b.alpha * ((b.tick - 0.85f) / 0.15f).coerceIn(0f, 1f), style = line)
                }
            }
        }
    }
}

// ── the frame, moving ────────────────────────────────────────

/** Where a read's pulse rests when the frame opens on it (as a screen test does): the badge full, the flash over. */
private const val PEAK = 0.5f

/** The badge's size over its life [t] (0 to 1): it pops a little past full, then settles. */
private fun popScale(t: Float): Float = when {
    t < 0.16f -> 0.6f + 0.5f * (t / 0.16f)
    t < 0.30f -> 1.1f - 0.1f * ((t - 0.16f) / 0.14f)
    else -> 1f
}

/** Whether Android's animations are off (Settings → Accessibility → Remove animations): then only what must move does. */
@Composable
private fun rememberAnimationsOff(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
    }
}

/**
 * The frame over the camera. Its corners wait at the guide while the scanner looks, spring onto the sheet's
 * corner squares once all four are found ([squares]: their centres in the camera frame, [frameW] × [frameH],
 * the sheet's TL, TR, BR, BL), and follow them as the phone moves. Held still, the sheet's outline traces itself
 * ([progress]); a read ([pulse]) flashes the sheet and pops a badge. The whole screen goes the colour of how a
 * sheet went: emerald for a moment when it's saved, violet while it's one scanned already ([ScanPhase.AGAIN]), red
 * while it has something to put right ([ScanPhase.FIX]). [aspect]: the sheet's corner squares' frame,
 * height over width; [turn]: the overlay's turn, so the guide, the sweep and the badge go the teacher's way.
 * With Android's animations off, nothing moves but what has to.
 */
@Composable
fun ScanFrame(
    phase: ScanPhase, squares: List<Offset>?, frameW: Int, frameH: Int, aspect: Float, progress: Float,
    pulse: ScanPulse?, turn: Int, modifier: Modifier = Modifier,
) = BoxWithConstraints(modifier.fillMaxSize()) {
    val dens = LocalDensity.current
    val d = dens.density
    val dir = LocalLayoutDirection.current
    val sw = constraints.maxWidth.toFloat(); val sh = constraints.maxHeight.toFloat()
    // the screen less the system bars and the keyboard, as the overlay's words and buttons have it
    val bars = WindowInsets.systemBars.union(WindowInsets.ime)
    val area = Rect(bars.getLeft(dens, dir).toFloat(), bars.getTop(dens).toFloat(), sw - bars.getRight(dens, dir), sh - bars.getBottom(dens))
    val still = rememberAnimationsOff()

    // a sheet lost for a moment (a flicker) keeps the corners where they are
    val lastSeen = remember { arrayOfNulls<List<Offset>>(1) }
    SideEffect { if (squares != null) lastSeen[0] = squares }
    var lost by remember { mutableStateOf(squares == null) }
    LaunchedEffect(squares == null) { if (squares == null) { delay(220); lost = true } else lost = false }
    val centers = (squares ?: lastSeen[0].takeIf { !lost })?.let { frameToScreen(it, frameW, frameH, sw, sh) }
    val onSheet = centers != null
    val target = centers?.let { bracketsOnSheet(it, aspect, 18 * d, 56 * d) } ?: guideOnScreen(area, turn, aspect, d).map { Bracket(it, 36 * d) }

    // the corners spring to where they're going; a new place taken mid-flight keeps their speed
    val at = remember { List(4) { Animatable(target[it].at, Offset.VectorConverter, Offset(0.5f, 0.5f)) } }
    val arm = remember { List(4) { Animatable(target[it].arm, 0.5f) } }
    val goal = rememberUpdatedState(target)
    LaunchedEffect(Unit) {
        var prev: List<Offset>? = null
        snapshotFlow { goal.value }.collect { t ->
            // each corner takes the nearest of the new places, as it last went: they never cross over
            val order = matchOrder(prev ?: at.map { it.value }, t) { it.at }
            prev = order.map { it.at }
            order.forEachIndexed { i, b ->
                launch { if (still) at[i].snapTo(b.at) else at[i].animateTo(b.at, spring(0.85f, 500f)) }
                launch { if (still) arm[i].snapTo(b.arm) else arm[i].animateTo(b.arm, spring(0.85f, 500f)) }
            }
        }
    }

    val from = animateColorAsState(phase.from, tween(250), label = "from")
    val to = animateColorAsState(phase.to, tween(250), label = "to")
    val outline = animateFloatAsState(if (onSheet) 1f else 0f, tween(200), label = "outline")
    val read = phase == ScanPhase.READ || phase == ScanPhase.AGAIN || phase == ScanPhase.FIX
    val traced = when { !onSheet -> 0f; read -> 1f; phase == ScanPhase.FOUND -> progress.coerceIn(0f, 1f); else -> 0f }
    val trace = animateFloatAsState(traced, tween(140, easing = LinearEasing), label = "trace")
    // violet or red: the whole screen says so for as long as it lasts (a sheet saved flashes it emerald, below)
    val washed = phase == ScanPhase.AGAIN || phase == ScanPhase.FIX
    val wash = animateFloatAsState(if (washed) 1f else 0f, if (still) snap() else tween(220), label = "wash")

    // a read: the flash, the swell and the badge, over 1.15 s. One there already when the frame opens rests at its peak, then fades.
    val firstPulse = remember { pulse?.id }
    val life = remember { Animatable(if (pulse != null) PEAK else 1f) }
    LaunchedEffect(pulse?.id) {
        when {
            pulse == null -> return@LaunchedEffect
            pulse.id == firstPulse -> { delay(900); life.animateTo(1f, tween(250)) }
            still -> { life.snapTo(PEAK); delay(900); life.snapTo(1f) }
            else -> { life.snapTo(0f); life.animateTo(1f, tween(1150, easing = LinearEasing)) }
        }
    }

    // a problem: one quick shake, not again within 1.5 s (the tilt can hover at the limit), nor as the screen opens
    val problem = phase == ScanPhase.PROBLEM
    val shake = remember { Animatable(1f) }
    val shook = remember { longArrayOf(System.currentTimeMillis()) }
    LaunchedEffect(problem) {
        val now = System.currentTimeMillis()
        if (!problem || still || now - shook[0] < 1500) return@LaunchedEffect
        shook[0] = now
        shake.snapTo(0f); shake.animateTo(1f, tween(360, easing = LinearEasing))
    }

    // landing on a sheet: rings close in on its corner squares
    val rings = remember { Animatable(1f) }
    val wasOff = remember { booleanArrayOf(!onSheet) }
    LaunchedEffect(onSheet) {
        if (!onSheet) { wasOff[0] = true; return@LaunchedEffect }
        if (!wasOff[0] || still) return@LaunchedEffect
        wasOff[0] = false
        rings.snapTo(0f); rings.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
    }

    // looking: a band of light sweeps down the guide, and the corners breathe
    var sweep: State<Float>? = null
    var breath: State<Float>? = null
    if (!onSheet && phase == ScanPhase.LOOKING && !still) {
        val t = rememberInfiniteTransition(label = "looking")
        sweep = t.animateFloat(0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "sweep")
        breath = t.animateFloat(1f, 0.72f, infiniteRepeatable(tween(1500, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breath")
    }

    val side = centers?.let { squareSide(it, aspect) } ?: 0f
    Canvas(Modifier.fillMaxSize()) {
        val l = life.value
        val badge = pulse?.takeIf { l < 1f }?.let { p ->
            Badge(p.kind, popScale(l), ((l - 0.12f) / 0.23f).coerceIn(0f, 1f), if (l < 0.78f) 1f else ((1f - l) / 0.22f).coerceIn(0f, 1f))
        }
        val flash = if (l < 0.45f) 0.28f * (1f - l / 0.45f) else 0f
        val swell = if (l < 0.25f) 2f * sin(PI.toFloat() * l / 0.25f) else 0f
        val s = shake.value
        val saved = if (pulse?.kind == ScanPulse.Kind.SAVED && l < 0.6f) 0.75f * (1f - l / 0.6f) else 0f
        drawScreenWash(to.value, maxOf(wash.value, saved))
        drawScanFrame(
            FrameLook(
                corners = at.map { it.value }, arms = arm.map { it.value }, from = from.value, to = to.value,
                alpha = breath?.value ?: 1f, stroke = 5f + swell, outline = outline.value, trace = trace.value,
                fill = (if (onSheet) 0.10f else 0f) + flash,
                sweep = sweep?.value?.let { (it + 0.35f) % 1f }, down = userDown(turn),
                rings = rings.value.takeIf { it < 1f }, squares = centers.orEmpty(), square = side,
                badge = badge, turn = turn,
                shift = if (s < 1f) turnBy(Offset(1f, 0f), turn) * (7.dp.toPx() * sin(s * 6 * PI.toFloat()) * (1 - s)) else Offset.Zero,
            ),
        )
    }
}
