package com.omrscanner.app.ui.docs

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.docs.Corner
import com.omrscanner.app.docs.Quad
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.theme.Ink
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ── Trim & straighten: the page's corners on its picture, and how level its lines lie ──

/** The editor's own colours: dark, so the paper's edges stand out against it. */
private val EditorBg = Color(0xFF141518)
private val PanelBg = Color(0xFF1D1F23)
private val ButtonBg = Color(0xFF272A2F)
private val ButtonLine = Color(0xFF3B3F46)
private val OnDark = Color(0xFFF2F3F5)
private val OnDarkMuted = Color(0xFFA9AEB6)
/** The app's green, lightened to stand out on the dark. */
private val Mint = Color(0xFF6EDDB4)

/** The smallest share of the picture an outline may keep. */
private const val MIN_AREA = 0.04f

@Composable
fun TrimScreen(vm: AppViewModel, nav: NavController, docId: Long, pageId: Long) {
    val docs by vm.documents.collectAsStateWithLifecycle()
    val page = docs.firstOrNull { it.doc.id == docId }?.pages?.firstOrNull { it.id == pageId } ?: return
    val art = LocalPageArt.current
    val picture by produceState<Bitmap?>(null, page.imagePath, page.rotation) { value = art?.picture(page, 1600) }
    val image = remember(picture) { picture?.asImageBitmap() }
    val scope = rememberCoroutineScope()
    // Edited on the picture as shown, turned as the page is; stored on the picture as scanned.
    var quad by remember(page.id) { mutableStateOf((Quad.decode(page.crop) ?: Quad.FULL).turned(page.rotation)) }
    var skew by remember(page.id) { mutableFloatStateOf(page.skew) }
    var finding by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    TrimContent(
        image, quad, skew, finding, note,
        onQuad = { quad = it; note = null },
        onSkew = { skew = it; note = null },
        onAuto = {
            scope.launch {
                finding = true
                val found = vm.findEdges(page)?.takeUnless { it.isFull(0.01f) }
                val crop = found ?: quad.turned(-page.rotation)
                val level = vm.findSkew(page.copy(crop = crop.takeUnless { it.isFull() }?.encode(), skew = 0f))
                quad = crop.turned(page.rotation)
                skew = level ?: 0f
                val turned = level != null && abs(level) >= 0.1f
                note = when {
                    found != null && turned -> "Trimmed to the page's edges and straightened ${degrees(level!!)}"
                    found != null -> "Trimmed to the page's edges"
                    turned -> "Straightened ${degrees(level!!)}. No other edge stands out, so drag the corners if the page needs trimming."
                    else -> "No page edge stands out here. Drag the corners onto the page's corners."
                }
                finding = false
            }
        },
        onReset = { quad = Quad.FULL; skew = 0f; note = null },
        onCancel = { nav.popBackStack() },
        onDone = { vm.saveTrim(page, quad.turned(-page.rotation), skew); nav.popBackStack() },
    )
}

/**
 * The picture as scanned with the page's outline on it: drag a corner (a magnifier shows it close up) to where
 * the paper's corner is; the slider turns the picture until the lines of text lie level against the grid. Auto
 * finds both; Reset is the whole picture, unturned.
 */
@Composable
fun TrimContent(
    picture: ImageBitmap?, quad: Quad, skew: Float, finding: Boolean, note: String?,
    onQuad: (Quad) -> Unit, onSkew: (Float) -> Unit, onAuto: () -> Unit, onReset: () -> Unit, onCancel: () -> Unit, onDone: () -> Unit,
    magnify: Int? = null,
) {
    var active by remember { mutableStateOf(magnify) }
    var straightening by remember { mutableStateOf(false) }
    // An outline dragged down to a sliver is a slip of the finger, not a page.
    val tooSmall = quad.area() < MIN_AREA
    Column(Modifier.fillMaxSize().background(EditorBg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onCancel) { Icon(Icons.Outlined.Close, contentDescription = "Cancel", tint = OnDark) }
            Text("Trim & straighten", color = OnDark, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 4.dp))
            Button(
                onClick = onDone, enabled = !tooSmall && !finding, shape = RoundedCornerShape(999.dp), contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Ink, disabledContainerColor = ButtonBg, disabledContentColor = OnDarkMuted),
            ) { Text("Done", fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp, vertical = 18.dp), contentAlignment = Alignment.Center) {
            if (picture == null) CircularProgressIndicator(color = Mint)
            else TrimCanvas(picture, quad, skew, active, straightening, onQuad) { active = it }
        }
        Column(Modifier.fillMaxWidth().background(PanelBg).padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Straighten, contentDescription = null, tint = OnDarkMuted, modifier = Modifier.size(20.dp))
                Text("Straighten", color = OnDark, fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 10.dp))
                Text(degrees(skew), color = if (skew == 0f) OnDarkMuted else Mint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(contentAlignment = Alignment.Center) {
                // Level: the mark in the middle.
                Box(Modifier.size(2.dp, 14.dp).background(OnDarkMuted))
                Slider(
                    value = skew,
                    onValueChange = { v -> straightening = true; onSkew(if (abs(v) < 0.3f) 0f else (v * 10).roundToInt() / 10f) },
                    onValueChangeFinished = { straightening = false },
                    valueRange = -15f..15f,
                    colors = SliderDefaults.colors(thumbColor = OnDark, activeTrackColor = ButtonLine, inactiveTrackColor = ButtonLine),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                DarkButton(Icons.Outlined.AutoFixHigh, if (finding) "Finding…" else "Auto", onAuto, Modifier.weight(1f), enabled = !finding && picture != null)
                DarkButton(Icons.Outlined.Restore, "Reset", onReset, Modifier.weight(1f), enabled = !finding)
            }
            Text(
                when {
                    tooSmall -> "That outline is too small to be the page. Drag the corners out to the paper's corners."
                    else -> note ?: "Drag a corner onto the paper's corner. The slider turns the page until its lines lie level."
                },
                color = OnDarkMuted, fontSize = 13.sp, minLines = 2, modifier = Modifier.padding(top = 10.dp),
            )
        }
    }
}

@Composable
private fun DarkButton(icon: ImageVector, text: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, ButtonLine),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = ButtonBg, contentColor = OnDark, disabledContainerColor = ButtonBg, disabledContentColor = OnDarkMuted),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** "0°", "+1.5°", "−2°". */
private fun degrees(v: Float): String = when {
    v == 0f -> "0°"
    else -> (if (v > 0) "+" else "−") + String.format(Locale.US, "%.1f", abs(v)).removeSuffix(".0") + "°"
}

/** Where the picture is drawn in the editor: whole, as large as fits, turned [skew]° clockwise about the middle. */
private class Fit(w: Float, h: Float, val iw: Int, val ih: Int, skew: Float) {
    private val c = cos(Math.toRadians(skew.toDouble())).toFloat()
    private val s = sin(Math.toRadians(skew.toDouble())).toFloat()
    val scale = min(w / (iw * abs(c) + ih * abs(s)), h / (iw * abs(s) + ih * abs(c)))
    val dw = iw * scale
    val dh = ih * scale
    val centre = Offset(w / 2, h / 2)

    fun toScreen(p: Corner): Offset {
        val dx = (p.x - 0.5f) * dw
        val dy = (p.y - 0.5f) * dh
        return centre + Offset(dx * c - dy * s, dx * s + dy * c)
    }

    fun toPicture(o: Offset): Corner {
        val d = o - centre
        val dx = d.x * c + d.y * s
        val dy = -d.x * s + d.y * c
        return Corner((dx / dw + 0.5f).coerceIn(0f, 1f), (dy / dh + 0.5f).coerceIn(0f, 1f))
    }
}

@Composable
private fun TrimCanvas(
    img: ImageBitmap, quad: Quad, skew: Float, active: Int?, straightening: Boolean,
    onQuad: (Quad) -> Unit, onActive: (Int?) -> Unit,
) {
    val d = LocalDensity.current
    val touch = with(d) { 40.dp.toPx() }
    val q by rememberUpdatedState(quad)
    val sk by rememberUpdatedState(skew)
    Canvas(
        Modifier.fillMaxSize().pointerInput(img) {
            var which: Int? = null
            var grab = Offset.Zero
            detectDragGestures(
                onDragStart = { at ->
                    val f = Fit(size.width.toFloat(), size.height.toFloat(), img.width, img.height, sk)
                    val pts = q.corners.map { f.toScreen(it) }
                    val i = pts.indices.minBy { (pts[it] - at).getDistance() }
                    if ((pts[i] - at).getDistance() <= touch) {
                        which = i
                        grab = pts[i] - at
                        onActive(i)
                    }
                },
                onDrag = { change, _ ->
                    val i = which ?: return@detectDragGestures
                    change.consume()
                    val f = Fit(size.width.toFloat(), size.height.toFloat(), img.width, img.height, sk)
                    val cs = q.corners.toMutableList()
                    cs[i] = f.toPicture(change.position + grab)
                    onQuad(Quad(cs[0], cs[1], cs[2], cs[3]))
                },
                onDragEnd = { which = null; onActive(null) },
                onDragCancel = { which = null; onActive(null) },
            )
        },
    ) {
        val f = Fit(size.width, size.height, img.width, img.height, skew)
        val topLeft = f.centre - Offset(f.dw / 2, f.dh / 2)
        rotate(skew, f.centre) {
            drawImage(
                img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset(topLeft.x.roundToInt(), topLeft.y.roundToInt()), dstSize = IntSize(f.dw.roundToInt(), f.dh.roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
        }
        val pts = quad.corners.map { f.toScreen(it) }
        val outline = closed(pts)
        // What is cut away, dimmed: the picture outside the outline.
        val shade = Path().apply {
            fillType = PathFillType.EvenOdd
            addPath(closed(listOf(Corner(0f, 0f), Corner(1f, 0f), Corner(1f, 1f), Corner(0f, 1f)).map { f.toScreen(it) }))
            addPath(outline)
        }
        drawPath(shade, Color.Black.copy(alpha = 0.58f))
        if (straightening) {
            // A level grid to line the text up with.
            val step = 28.dp.toPx()
            var y = step / 2
            while (y < size.height) { drawLine(Color.White.copy(alpha = 0.22f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx()); y += step }
        }
        drawPath(outline, Color.White, style = Stroke(2.dp.toPx()))
        pts.forEachIndexed { i, p ->
            drawCircle(Color.Black.copy(alpha = 0.3f), 14.dp.toPx(), p)
            drawCircle(if (i == active) Mint else Color.White, 11.dp.toPx(), p)
            drawCircle(EditorBg, 3.dp.toPx(), p)
        }
        active?.let { magnifier(img, f, quad, it, skew) }
    }
}

private fun closed(pts: List<Offset>) = Path().apply {
    moveTo(pts[0].x, pts[0].y)
    for (k in 1 until pts.size) lineTo(pts[k].x, pts[k].y)
    close()
}

/**
 * A round close-up of corner [i], where the finger dragging it doesn't hide it: just above the corner, or
 * beside it (towards the middle) when there's no room above. The picture three times larger, the outline, and
 * cross-hairs on the corner.
 */
private fun DrawScope.magnifier(img: ImageBitmap, f: Fit, quad: Quad, i: Int, skew: Float) {
    val r = 58.dp.toPx()
    val gap = 40.dp.toPx()
    val corner = quad.corners[i]
    val p = f.toScreen(corner)
    val above = Offset(p.x, p.y - r - gap)
    val spot = if (above.y - r >= 0) above else Offset(if (p.x < size.width / 2) p.x + r + gap else p.x - r - gap, p.y)
    val at = Offset(spot.x.coerceIn(r, size.width - r), spot.y.coerceIn(r, size.height - r))
    val k = f.scale * 3f
    val px = corner.x * img.width
    val py = corner.y * img.height
    val lens = Path().apply { addOval(Rect(at, r)) }
    drawCircle(Color.Black.copy(alpha = 0.35f), r + 4.dp.toPx(), at)
    clipPath(lens) {
        drawRect(EditorBg, topLeft = at - Offset(r, r), size = Size(2 * r, 2 * r))
        rotate(skew, at) {
            drawImage(
                img, srcOffset = IntOffset.Zero, srcSize = IntSize(img.width, img.height),
                dstOffset = IntOffset((at.x - px * k).roundToInt(), (at.y - py * k).roundToInt()),
                dstSize = IntSize((img.width * k).roundToInt(), (img.height * k).roundToInt()),
                filterQuality = FilterQuality.High,
            )
            drawPath(closed(quad.corners.map { Offset(at.x + (it.x * img.width - px) * k, at.y + (it.y * img.height - py) * k) }), Color.White, style = Stroke(1.5.dp.toPx()))
        }
        val arm = 12.dp.toPx()
        drawLine(Mint, at - Offset(arm, 0f), at + Offset(arm, 0f), 2.dp.toPx())
        drawLine(Mint, at - Offset(0f, arm), at + Offset(0f, arm), 2.dp.toPx())
    }
    drawCircle(Color.White, r, at, style = Stroke(2.5.dp.toPx()))
}
