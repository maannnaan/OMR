package com.omrscanner.app.ui.docs

import android.graphics.Bitmap
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Contrast
import androidx.compose.material.icons.outlined.CropFree
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.docs.Look
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.BrandSoft
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Line
import com.omrscanner.app.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// The pieces the document screens share: where page pictures come from, a page as it will come out, the
// scanning tips, and the tool buttons.

/**
 * Where the document screens get their page pictures: the phone's renderer (AppViewModel.art), or ready-made
 * pictures in the screenshot tests. Pages are drawn untouched by their quarter turns; the screens turn them as
 * they show them, so a turn is instant and animates.
 */
interface PageArt {
    /** [page] drawn in [look], not turned, if it was drawn lately: at once, without drawing it. */
    fun cached(page: DocPageEntity, maxDim: Int, look: Look): Bitmap?

    /** [page] drawn in [look], not turned, its longer side [maxDim] pixels; null if its picture is gone. */
    suspend fun render(page: DocPageEntity, maxDim: Int, look: Look): Bitmap?

    /** The picture as scanned: untrimmed, unstraightened, in its own colours, turned as the page is. */
    suspend fun picture(page: DocPageEntity, maxDim: Int): Bitmap?
}

val LocalPageArt = staticCompositionLocalOf<PageArt?> { null }

/** A page's picture as the screen has it: [bitmap] (perhaps of an earlier state of the page, while [drawing] the new one). */
class PagePicture(val bitmap: Bitmap?, val drawing: Boolean, val missing: Boolean)

/**
 * [page] in [look] at [maxDim], kept on screen while a change (a new look, a trim) is drawn, so nothing flashes
 * white: the old picture stays until the new one is ready.
 */
@Composable
fun pagePicture(page: DocPageEntity, maxDim: Int, look: Look = Look.of(page.filter)): PagePicture {
    val art = LocalPageArt.current ?: return PagePicture(null, drawing = false, missing = false)
    // What the picture depends on: not where the page sits in the document, nor its quarter turns.
    val key = page.copy(position = 0, rotation = 0)
    val want = Triple(key, maxDim, look)
    val ready = remember(want) { art.cached(key, maxDim, look) }
    var drawn by remember { mutableStateOf<Pair<Any, Bitmap?>?>(null) }
    LaunchedEffect(want) {
        if (ready == null) drawn = want to art.render(key, maxDim, look)
    }
    val done = drawn?.takeIf { it.first == want }
    val fresh = ready ?: done?.second
    val shown = remember { arrayOfNulls<Bitmap>(1) }
    if (fresh != null) shown[0] = fresh
    return PagePicture(fresh ?: shown[0], drawing = fresh == null && done == null, missing = done != null && done.second == null)
}

/**
 * The page's quarter turns as an angle that animates the short way round (270° to 0° turns on to 360°, not back
 * three quarters).
 */
@Composable
fun animatedTurn(rotation: Int): Float {
    val target = remember { floatArrayOf(rotation.toFloat()) }
    val delta = (((rotation - target[0]) % 360f) + 540f) % 360f - 180f
    target[0] += delta
    return animateFloatAsState(target[0], tween(280, easing = FastOutSlowInEasing), label = "turn").value
}

/**
 * A page as it will come out, on paper with a soft shadow, as large as fits in the space given and turned as
 * the page is. [stacked]: a second sheet peeks out behind it (a document of several pages).
 */
@Composable
fun PageView(
    page: DocPageEntity, maxDim: Int, modifier: Modifier = Modifier, look: Look = Look.of(page.filter),
    shadow: Dp = 3.dp, corner: Dp = 3.dp, stacked: Boolean = false,
) {
    val pic = pagePicture(page, maxDim, look)
    val turn = animatedTurn(page.rotation)
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val bmp = pic.bitmap
        // A4's shape until the picture comes.
        val iw = bmp?.width?.toFloat() ?: 1000f
        val ih = bmp?.height?.toFloat() ?: 1414f
        val r = Math.toRadians(turn.toDouble())
        val c = abs(cos(r)).toFloat()
        val s = abs(sin(r)).toFloat()
        val scale = min(constraints.maxWidth / (iw * c + ih * s), constraints.maxHeight / (iw * s + ih * c))
        val d = LocalDensity.current
        val w = with(d) { (iw * scale).toDp() }
        val h = with(d) { (ih * scale).toDp() }
        val shape = RoundedCornerShape(corner)
        if (stacked) {
            Box(
                Modifier.size(w, h).graphicsLayer {
                    rotationZ = turn + 3.5f; translationX = 3.dp.toPx(); translationY = 2.dp.toPx()
                    shadowElevation = shadow.toPx(); this.shape = shape; clip = true
                }.background(Color(0xFFFBFAF7)),
            )
        }
        Box(
            Modifier.size(w, h).graphicsLayer { rotationZ = turn; shadowElevation = shadow.toPx(); this.shape = shape; clip = true }.background(Color.White),
            contentAlignment = Alignment.Center,
        ) {
            if (bmp != null) {
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(img, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
            }
            when {
                pic.missing -> Icon(Icons.Outlined.BrokenImage, contentDescription = "Picture missing", tint = Muted)
                pic.drawing -> CircularProgressIndicator(Modifier.size(20.dp), color = Brand, strokeWidth = 2.dp)
            }
        }
    }
}

/** What each look is for, in a few words. */
val Look.hint: String
    get() = when (this) {
        Look.CLEAN -> "White paper, colours kept"
        Look.GREY -> "Grey, like a photocopy"
        Look.BW -> "Sharp black text, smallest file"
        Look.ORIGINAL -> "As it was scanned"
    }

/** What makes Google's scanner find the page's edges well, in three lines with pictures. */
@Composable
fun ScanTips(modifier: Modifier = Modifier) = Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
    Tip(Icons.Outlined.Contrast, "A darker surface behind the paper", "The edges are found where the paper meets what's behind it.")
    Tip(Icons.Outlined.CropFree, "The whole page in view", "Leave a little room around it, and hold the phone straight above.")
    Tip(Icons.Outlined.WbSunny, "No shadow across the page", "Light from above or beside you. Your own shadow is the usual one.")
}

@Composable
private fun Tip(icon: ImageVector, title: String, body: String) = Row(verticalAlignment = Alignment.Top) {
    Box(Modifier.size(40.dp).clip(CircleShape).background(BrandSoft), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = Brand, modifier = Modifier.size(22.dp))
    }
    Column(Modifier.padding(start = 14.dp)) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Text(body, fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 2.dp))
    }
}

/** The tips, once, before the first scan. */
@Composable
fun ScanTipsDialog(onStart: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("For a sharp scan") },
    text = { ScanTips() },
    confirmButton = { TextButton(onClick = onStart) { Text("Start scanning", color = Brand, fontWeight = FontWeight.SemiBold) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Muted) } },
)

@Composable
fun IdCardHelp(dismiss: () -> Unit, start: () -> Unit) = AlertDialog(
    onDismissRequest = dismiss,
    title = { Text("Scan an ID card") },
    text = { Text("Scan the front of the card, then turn it over and scan the back. Both sides go on one A4 page at their real size, so a printout works as a photocopy.", fontSize = 15.sp) },
    confirmButton = { TextButton(onClick = start) { Text("Start", color = Brand, fontWeight = FontWeight.SemiBold) } },
    dismissButton = { TextButton(onClick = dismiss) { Text("Cancel", color = Muted) } },
)

/** A tool under the page: its icon over its name. */
@Composable
fun ToolButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = Ink, enabled: Boolean = true) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (enabled) color else Line, modifier = Modifier.size(24.dp))
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = if (enabled) color else Muted, modifier = Modifier.padding(top = 4.dp))
    }
}

/** "Today", "3 Dec", "3 Dec 2025". */
fun shortDate(millis: Long, now: Long = System.currentTimeMillis()): String {
    val a = Calendar.getInstance().apply { timeInMillis = millis }
    val b = Calendar.getInstance().apply { timeInMillis = now }
    val sameYear = a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
    return when {
        sameYear && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR) -> "Today"
        sameYear -> SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(millis))
        else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(millis))
    }
}
