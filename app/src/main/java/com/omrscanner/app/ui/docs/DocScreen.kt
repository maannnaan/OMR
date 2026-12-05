package com.omrscanner.app.ui.docs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.docs.Look
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.EmptyState
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.TopBar
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.BrandSoft
import com.omrscanner.app.ui.theme.CardBg
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Line
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.PageBg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

// ── One document: its pages in order, then a PDF ────────────

/** What the last scan into a document did, for the banner over its pages. */
data class ScanSummary(val added: Int, val checking: Boolean, val turned: Set<Long>)

@Composable
fun DocEditorScreen(vm: AppViewModel, nav: NavController, docId: Long) {
    val docs by vm.documents.collectAsStateWithLifecycle()
    val d = docs.firstOrNull { it.doc.id == docId } ?: return
    var dialog by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scan = rememberDocumentScanner(vm) { uris, kind -> vm.importScan(uris, kind == ScanKind.ID_CARD, docId) {} }
    val note = vm.scanNote?.takeIf { it.docId == docId }
    DocContent(
        d, note?.let { ScanSummary(it.added, it.checking, it.turned.keys) },
        onBack = { nav.popBackStack() },
        onOpen = { nav.navigate(Routes.page(docId, it.id)) },
        onReorder = { vm.reorder(it) },
        onAdd = { scan(ScanKind.PAGES) },
        onShare = { dialog = "export" },
        onRename = { dialog = "rename" },
        onIdCard = { dialog = "id" },
        onReverse = { vm.reorder(d.pages.reversed()); vm.toast("Page order reversed") },
        onPhotos = { busy = true; vm.sharePhotos(d.pages, d.doc.title) { busy = false } },
        onDelete = { dialog = "delete" },
        onUndo = { vm.undoTurns() },
        onDismissNote = { vm.dismissScanNote() },
        busy = busy,
    )
    when (dialog) {
        "export" -> ExportSheet(vm, d.pages, d.doc.title) { dialog = null }
        "id" -> IdCardHelp({ dialog = null }) { dialog = null; scan(ScanKind.ID_CARD) }
        "rename" -> TextDialog("Document name", d.doc.title, { vm.renameDoc(d.doc, it.ifBlank { d.doc.title }) }, { dialog = null })
        "delete" -> ConfirmDialog(
            "Delete “${d.doc.title}”?", "Its ${plural(d.pages.size, "page")} will be removed from this phone.", "Delete",
            { vm.deleteDoc(docId); nav.popBackStack() }, { dialog = null },
        )
    }
}

/**
 * A document's pages as they will come out, numbered in the order the PDF follows: hold one and drag it to move
 * it. Adding pages and making the PDF stay at the foot; renaming and the rest are at the top.
 */
@Composable
fun DocContent(
    d: DocWithPages, summary: ScanSummary?,
    onBack: () -> Unit, onOpen: (DocPageEntity) -> Unit, onReorder: (List<DocPageEntity>) -> Unit,
    onAdd: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onIdCard: () -> Unit, onReverse: () -> Unit,
    onPhotos: () -> Unit, onDelete: () -> Unit, onUndo: () -> Unit, onDismissNote: () -> Unit, busy: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(PageBg).systemBarsPadding()) {
        TopBar(d.doc.title, onBack, subtitle = plural(d.pages.size, "page")) {
            IconButton(onClick = onRename) { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = "Rename", tint = Ink) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More", tint = Ink) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DocMenuItem("Add an ID card", Icons.Outlined.CreditCard) { menu = false; onIdCard() }
                    if (d.pages.size > 1) DocMenuItem("Reverse page order", Icons.Outlined.SwapVert) { menu = false; onReverse() }
                    DocMenuItem("Share as photos", Icons.Outlined.Image, enabled = d.pages.isNotEmpty()) { menu = false; onPhotos() }
                    DocMenuItem("Delete document", Icons.Outlined.Delete, color = Bad) { menu = false; onDelete() }
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Brand, trackColor = Line)
        if (summary != null) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { ScanBanner(summary, onUndo, onDismissNote) }
        if (d.pages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { EmptyState(Icons.Outlined.DocumentScanner, "No pages", "Add pages to this document.") }
        } else {
            PageGrid(d.pages, summary?.turned.orEmpty(), onOpen, onReorder, Modifier.weight(1f))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton("Add pages", onAdd, Modifier.weight(1f), icon = Icons.Outlined.Add)
            PrimaryButton("Share PDF", onShare, Modifier.weight(1.3f), enabled = d.pages.isNotEmpty(), icon = Icons.Outlined.PictureAsPdf)
        }
    }
}

/** "Checking which way up…", then "Turned 2 pages upright · Undo". */
@Composable
private fun ScanBanner(s: ScanSummary, onUndo: () -> Unit, onDismiss: () -> Unit) {
    val fg = if (s.checking) Ink else Brand
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (s.checking) InsetBg else BrandSoft)
            .heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (s.checking) CircularProgressIndicator(Modifier.size(20.dp), color = Brand, strokeWidth = 2.dp)
        else Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = null, tint = Brand, modifier = Modifier.size(22.dp))
        Text(
            if (s.checking) "Checking which way up the new pages are…" else "Turned ${plural(s.turned.size, "page")} upright",
            color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp),
        )
        if (!s.checking) {
            TextButton(onClick = onUndo) { Text("Undo", color = Brand, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
            IconButton(onClick = onDismiss) { Icon(Icons.Outlined.Close, contentDescription = "Dismiss", tint = Brand) }
        }
    }
}

@Composable
private fun PageGrid(pages: List<DocPageEntity>, turned: Set<Long>, onOpen: (DocPageEntity) -> Unit, onReorder: (List<DocPageEntity>) -> Unit, modifier: Modifier) {
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val mover = remember { PageMover(grid, scope) }
    // The order on screen: the database's, except while a page is being dragged, when the pages may change (a
    // turn coming in) but keep the order the drag has made.
    var order by remember { mutableStateOf(pages) }
    LaunchedEffect(pages) {
        order = if (mover.dragging == null) pages else {
            val now = pages.associateBy { it.id }
            order.mapNotNull { now[it.id] } + pages.filter { p -> order.none { it.id == p.id } }
        }
    }
    mover.move = { a, b ->
        val from = order.indexOfFirst { it.id == a }
        val to = order.indexOfFirst { it.id == b }
        if (from >= 0 && to >= 0) {
            // The grid keeps its first tile where it is on screen; when that tile is one of the two moving, hold
            // the place instead, or the grid jumps.
            if (from == grid.firstVisibleItemIndex || to == grid.firstVisibleItemIndex) {
                scope.launch { grid.scrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset) }
            }
            order = order.toMutableList().apply { add(to, removeAt(from)) }
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    mover.drop = { if (order.map { it.id } != pages.map { it.id }) onReorder(order) }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp), modifier = modifier, state = grid,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(order, key = { _, p -> p.id }) { i, p ->
            val lifted = mover.dragging == p.id || mover.settling == p.id
            fun moveTo(j: Int): Boolean {
                onReorder(order.toMutableList().apply { add(j, removeAt(i)) })
                return true
            }
            PageTile(
                p, i + 1, turnedNow = p.id in turned, lifted = mover.dragging == p.id,
                modifier = (if (lifted) Modifier.zIndex(1f).graphicsLayer { mover.offsetOf(p.id).let { translationX = it.x; translationY = it.y } } else Modifier.animateItem())
                    .semantics {
                        customActions = listOfNotNull(
                            if (i > 0) CustomAccessibilityAction("Move earlier") { moveTo(i - 1) } else null,
                            if (i < order.size - 1) CustomAccessibilityAction("Move later") { moveTo(i + 1) } else null,
                        )
                    },
                onOpen = { onOpen(p) },
                gesture = Modifier.pointerInput(p.id) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        mover.start(p.id)
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        held.consume()
                        drag(held.id) { change ->
                            mover.drag(change.positionChange())
                            change.consume()
                        }
                        mover.end()
                        // The finger lifting is not a tap that opens the page.
                        currentEvent.changes.forEach { it.consume() }
                    }
                },
            )
        }
        if (order.size > 1) item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
            Hint("Hold a page and drag it to change the order.", Modifier.padding(top = 4.dp))
        }
    }
}

/**
 * A page picked up and dragged across the grid: it follows the finger, the pages it passes over make way, the
 * grid scrolls on while it is held near the top or bottom, and it settles into its place when let go.
 */
private class PageMover(private val grid: LazyGridState, private val scope: CoroutineScope) {
    var dragging by mutableStateOf<Long?>(null)
        private set
    var settling by mutableStateOf<Long?>(null)
        private set
    var move: (from: Long, to: Long) -> Unit = { _, _ -> }
    var drop: () -> Unit = {}

    /** Where the tile was in the grid when it was picked up, and how far the finger has taken it since. */
    private var grabbedAt = Offset.Zero
    private var moved by mutableStateOf(Offset.Zero)
    private val settle = Animatable(Offset.Zero, Offset.VectorConverter)
    private var scrolling: Job? = null
    private var speed = 0f

    private fun info(key: Long) = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    /** How far from its place in the grid the tile is drawn. */
    fun offsetOf(key: Long): Offset = when (key) {
        dragging -> info(key)?.let { grabbedAt + moved - it.offset.toOffset() } ?: Offset.Zero
        settling -> settle.value
        else -> Offset.Zero
    }

    fun start(key: Long) {
        val tile = info(key) ?: return
        settling = null
        grabbedAt = tile.offset.toOffset()
        moved = Offset.Zero
        dragging = key
    }

    fun drag(by: Offset) {
        if (dragging == null) return
        moved += by
        swapIfOver()
        // Held within the edge zone at the top or bottom: scroll, faster the deeper in.
        val key = dragging ?: return
        val tile = info(key) ?: return
        val top = (grabbedAt + moved).y
        val bottom = top + tile.size.height
        val zone = tile.size.height * 0.35f
        val start = grid.layoutInfo.viewportStartOffset
        val end = grid.layoutInfo.viewportEndOffset
        speed = when {
            bottom > end - zone -> ((bottom - (end - zone)) / zone).coerceAtMost(1.5f) * 22f
            top < start + zone -> -((start + zone - top) / zone).coerceAtMost(1.5f) * 22f
            else -> 0f
        }
        if (speed != 0f && scrolling?.isActive != true) {
            scrolling = scope.launch {
                while (isActive && dragging != null && speed != 0f) {
                    withFrameNanos { }
                    grid.scrollBy(speed)
                    swapIfOver()
                }
            }
        }
    }

    /** When the dragged tile's middle is over another page, they change places. */
    private fun swapIfOver() {
        val key = dragging ?: return
        val tile = info(key) ?: return
        val centre = grabbedAt + moved + Offset(tile.size.width / 2f, tile.size.height / 2f)
        val over = grid.layoutInfo.visibleItemsInfo.firstOrNull { other ->
            other.key != key && other.key is Long &&
                centre.x >= other.offset.x && centre.x <= other.offset.x + other.size.width &&
                centre.y >= other.offset.y && centre.y <= other.offset.y + other.size.height
        }
        if (over != null) move(key, over.key as Long)
    }

    fun end() {
        val key = dragging ?: return
        val from = offsetOf(key)
        speed = 0f
        scrolling?.cancel()
        dragging = null
        settling = key
        scope.launch {
            settle.snapTo(from)
            settle.animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow))
            if (settling == key) settling = null
        }
        drop()
    }
}

/** A page in the document's grid: as it will come out, its number, its look, and whether it is trimmed. */
@Composable
private fun PageTile(p: DocPageEntity, number: Int, turnedNow: Boolean, lifted: Boolean, modifier: Modifier, onOpen: () -> Unit, gesture: Modifier) {
    val lift by animateFloatAsState(if (lifted) 1f else 0f, label = "lift")
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.graphicsLayer {
            val s = 1f + 0.05f * lift
            scaleX = s; scaleY = s
            shadowElevation = 14.dp.toPx() * lift
            this.shape = shape
        }
            .clip(shape).background(CardBg).border(1.dp, if (lifted) Brand else Line, shape)
            .clickable(onClickLabel = "Open page $number", onClick = onOpen)
            .then(gesture),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f).background(InsetBg)) {
            PageView(p, 400, Modifier.fillMaxSize().padding(14.dp), shadow = 2.dp)
            Box(Modifier.align(Alignment.TopStart).padding(8.dp).size(26.dp).clip(CircleShape).background(Ink), contentAlignment = Alignment.Center) {
                Text("$number", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            }
            if (turnedNow) {
                Box(Modifier.align(Alignment.TopEnd).padding(8.dp).size(26.dp).clip(CircleShape).background(Brand), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.RotateRight, contentDescription = "Turned upright", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (p.kind == "id") "ID card" else Look.of(p.filter).label,
                fontSize = 13.sp, color = Muted, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(1f),
            )
            if (p.crop != null || abs(p.skew) >= 0.05f) Icon(Icons.Outlined.Crop, contentDescription = "Trimmed", tint = Muted, modifier = Modifier.size(16.dp))
        }
    }
}
