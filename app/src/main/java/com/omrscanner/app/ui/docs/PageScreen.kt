package com.omrscanner.app.ui.docs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.docs.Look
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.TopBar
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Line
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.PageBg

// ── One page: its look, trim, turn, retake ──────────────────

@Composable
fun PageEditorScreen(vm: AppViewModel, nav: NavController, docId: Long, pageId: Long) {
    val docs by vm.documents.collectAsStateWithLifecycle()
    val d = docs.firstOrNull { it.doc.id == docId }?.takeIf { it.pages.isNotEmpty() } ?: return
    var deleting by remember { mutableStateOf<Pair<DocPageEntity, Int>?>(null) }
    var retaking by rememberSaveable { mutableStateOf<Long?>(null) }
    val scan = rememberDocumentScanner(vm) { uris, _ -> d.pages.firstOrNull { it.id == retaking }?.let { vm.retake(it, uris) } }
    val start = remember { d.pages.indexOfFirst { it.id == pageId }.coerceAtLeast(0) }
    PageContent(
        d, start,
        onBack = { nav.popBackStack() },
        onLook = { p, look -> vm.setLook(p, look) },
        onLookForAll = { vm.setLookForAll(docId, it) },
        onTrim = { nav.navigate(Routes.trim(docId, it.id)) },
        onTurn = { vm.turn(it) },
        onRetake = { retaking = it.id; scan(if (it.kind == "id") ScanKind.ID_CARD else ScanKind.ONE_PAGE) },
        onDelete = { p, i -> deleting = p to i },
    )
    deleting?.let { (p, i) ->
        ConfirmDialog(
            "Delete page ${i + 1}?", "Its picture will be removed from this phone.", "Delete",
            { if (d.pages.size == 1) { vm.deleteDoc(docId); nav.popBackStack(Routes.DOCS, false) } else vm.deletePage(p) },
            { deleting = null },
        )
    }
}

/**
 * The document's pages one at a time, large: swipe between them, pinch or double-tap to look closer, hold the
 * button to compare with the page as scanned. Under it, each look drawn on this very page, and the tools.
 */
@Composable
fun PageContent(
    d: DocWithPages, startPage: Int, onBack: () -> Unit,
    onLook: (DocPageEntity, Look) -> Unit, onLookForAll: (Look) -> Unit,
    onTrim: (DocPageEntity) -> Unit, onTurn: (DocPageEntity) -> Unit, onRetake: (DocPageEntity) -> Unit, onDelete: (DocPageEntity, Int) -> Unit,
) {
    val pager = rememberPagerState(initialPage = startPage.coerceIn(0, d.pages.size - 1)) { d.pages.size }
    val i = pager.currentPage.coerceIn(0, d.pages.size - 1)
    val p = d.pages[i]
    val look = Look.of(p.filter)
    var zoomed by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().background(PageBg).systemBarsPadding()) {
        TopBar("Page ${i + 1} of ${d.pages.size}", onBack, subtitle = d.doc.title)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            HorizontalPager(
                pager, Modifier.fillMaxSize(), key = { d.pages[it].id }, userScrollEnabled = !zoomed, beyondViewportPageCount = 1,
            ) { k ->
                ZoomablePage(d.pages[k], compare = comparing && k == i) { if (k == pager.currentPage) zoomed = it }
            }
            if (look != Look.ORIGINAL) ComparePill(comparing, { comparing = it }, Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp))
        }
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(look.hint, fontSize = 14.sp, color = Muted, maxLines = 1, modifier = Modifier.weight(1f))
            if (d.pages.size > 1 && d.pages.any { it.filter != p.filter }) {
                TextButton(onClick = { onLookForAll(look) }) { Text("Use for all pages", color = Brand, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        LookStrip(p, look) { onLook(p, it) }
        Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(1.dp).background(Line))
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            ToolButton(Icons.Outlined.Crop, "Trim", { onTrim(p) }, Modifier.weight(1f), enabled = p.kind == "doc")
            ToolButton(Icons.AutoMirrored.Outlined.RotateRight, "Turn", { onTurn(p) }, Modifier.weight(1f))
            ToolButton(Icons.Outlined.PhotoCamera, "Retake", { onRetake(p) }, Modifier.weight(1f))
            ToolButton(Icons.Outlined.Delete, "Delete", { onDelete(p, i) }, Modifier.weight(1f), color = Bad)
        }
    }
}

/** The four looks, each drawn on this page, the chosen one ringed. */
@Composable
private fun LookStrip(p: DocPageEntity, current: Look, onLook: (Look) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Look.entries.forEach { l ->
            val on = l == current
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier.weight(1f).clip(shape).selectable(selected = on, role = Role.RadioButton) { onLook(l) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.82f).clip(shape).background(InsetBg).border(if (on) 2.dp else 1.dp, if (on) Brand else Line, shape)) {
                    PageView(p, 240, Modifier.fillMaxSize().padding(7.dp), look = l, shadow = 1.dp, corner = 2.dp)
                    if (on) {
                        Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(20.dp).clip(CircleShape).background(Brand), contentAlignment = Alignment.Center) {
                            Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                Text(
                    l.label, fontSize = 13.sp, color = if (on) Brand else Ink, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            }
        }
    }
}

/** Held down: the page as it was scanned, to see what the clean-up did. */
@Composable
private fun ComparePill(comparing: Boolean, onHold: (Boolean) -> Unit, modifier: Modifier) {
    val pill = RoundedCornerShape(999.dp)
    Row(
        modifier.shadow(4.dp, pill).clip(pill).background(if (comparing) Ink else Color.White).border(1.dp, if (comparing) Ink else Line, pill)
            .pointerInput(Unit) { detectTapGestures(onPress = { onHold(true); tryAwaitRelease(); onHold(false) }) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Compare, contentDescription = null, tint = if (comparing) Color.White else Ink, modifier = Modifier.size(18.dp))
        Text(
            if (comparing) "As scanned" else "Hold to compare", fontSize = 14.sp, fontWeight = FontWeight.Medium,
            color = if (comparing) Color.White else Ink, modifier = Modifier.padding(start = 8.dp),
        )
    }
}

/**
 * A page that pinches and double-taps to zoom (up to 5×) and pans while zoomed. Unzoomed, a swipe goes on to the
 * pager, to the next page.
 */
@Composable
private fun ZoomablePage(page: DocPageEntity, compare: Boolean, onZoomed: (Boolean) -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    fun clamp(o: Offset, s: Float): Offset {
        val mx = (s - 1) * size.width / 2f
        val my = (s - 1) * size.height / 2f
        return Offset(o.x.coerceIn(-mx, mx), o.y.coerceIn(-my, my))
    }
    fun reset() { scale = 1f; pan = Offset.Zero; onZoomed(false) }
    Box(
        Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { at ->
                    if (scale > 1.01f) reset() else {
                        val s = 2.5f
                        pan = clamp((Offset(size.width / 2f, size.height / 2f) - at) * (s - 1), s)
                        scale = s
                        onZoomed(true)
                    }
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val centre = Offset(size.width / 2f, size.height / 2f)
                            val s = (scale * zoom).coerceIn(1f, 5f)
                            val z = s / scale
                            // Zoom about the point between the fingers, and follow them as they move.
                            pan = clamp((centroid - centre) * (1 - z) + pan * z + event.calculatePan(), s)
                            scale = s
                            onZoomed(s > 1.01f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (scale < 1.03f) reset()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        PageView(
            page, 1800,
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp).graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
            look = if (compare) Look.ORIGINAL else Look.of(page.filter), shadow = 6.dp,
        )
    }
}
