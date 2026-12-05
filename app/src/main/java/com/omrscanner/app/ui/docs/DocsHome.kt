package com.omrscanner.app.ui.docs

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.data.DocWithPages
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.EmptyState
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.fieldColors
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.CardBg
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Line
import com.omrscanner.app.ui.theme.Muted

// A document scanner beside the OMR one: papers and ID cards, cleaned up and turned upright, shared as PDF.

/** The home screen's dialogs, and the export sheet: at most one at a time. */
private sealed interface HomeDialog {
    data object Tips : HomeDialog
    data object IdCard : HomeDialog
    data class Rename(val d: DocWithPages) : HomeDialog
    data class Delete(val d: DocWithPages) : HomeDialog
    data class Export(val d: DocWithPages) : HomeDialog
}

@Composable
fun DocsScreen(vm: AppViewModel, nav: NavController) {
    val docs by vm.documents.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<HomeDialog?>(null) }
    val scan = rememberDocumentScanner(vm) { uris, kind -> vm.importScan(uris, kind == ScanKind.ID_CARD, null) { id -> nav.navigate(Routes.doc(id)) } }
    // Back from a document: what its last scan did is old news.
    LaunchedEffect(Unit) { vm.dismissScanNote() }
    DocsHomeContent(
        docs,
        onBack = { nav.popBackStack() },
        onOpen = { nav.navigate(Routes.doc(it)) },
        onScan = { if (vm.settings.scanTipsSeen) scan(ScanKind.PAGES) else dialog = HomeDialog.Tips },
        onIdCard = { dialog = HomeDialog.IdCard },
        onShare = { dialog = HomeDialog.Export(it) },
        onRename = { dialog = HomeDialog.Rename(it) },
        onDelete = { dialog = HomeDialog.Delete(it) },
    )
    when (val d = dialog) {
        null -> {}
        HomeDialog.Tips -> ScanTipsDialog(onStart = { dialog = null; vm.settings.scanTipsSeen = true; scan(ScanKind.PAGES) }, onDismiss = { dialog = null })
        HomeDialog.IdCard -> IdCardHelp({ dialog = null }) { dialog = null; scan(ScanKind.ID_CARD) }
        is HomeDialog.Rename -> TextDialog("Document name", d.d.doc.title, { vm.renameDoc(d.d.doc, it.ifBlank { d.d.doc.title }) }, { dialog = null })
        is HomeDialog.Delete -> ConfirmDialog(
            "Delete “${d.d.doc.title}”?", "Its ${plural(d.d.pages.size, "page")} will be removed from this phone.", "Delete",
            { vm.deleteDoc(d.d.doc.id) }, { dialog = null },
        )
        is HomeDialog.Export -> ExportSheet(vm, d.d.pages, d.d.doc.title) { dialog = null }
    }
}

/**
 * The documents, newest first, each a card with its first page as it will come out; the two ways to scan stay
 * at the foot. With none yet, what makes a sharp scan.
 */
@Composable
fun DocsHomeContent(
    docs: List<DocWithPages>, onBack: () -> Unit, onOpen: (Long) -> Unit, onScan: () -> Unit, onIdCard: () -> Unit,
    onShare: (DocWithPages) -> Unit, onRename: (DocWithPages) -> Unit, onDelete: (DocWithPages) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = if (query.isBlank()) docs else docs.filter { it.doc.title.contains(query.trim(), ignoreCase = true) }
    Screen(
        title = "Documents", subtitle = "Papers and ID cards, as PDF", onBack = onBack,
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("ID card", onIdCard, Modifier.weight(1f), icon = Icons.Outlined.CreditCard)
                PrimaryButton("Scan pages", onScan, Modifier.weight(1.4f), icon = Icons.Outlined.DocumentScanner)
            }
        },
    ) {
        if (docs.isEmpty()) {
            item { EmptyState(Icons.Outlined.DocumentScanner, "No documents yet", "Scan a page, a form or an ID card. It comes out clean, straight and upright, ready to share as a PDF.") }
            item {
                AppCard(padding = 18.dp) {
                    Text("For a sharp scan", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    ScanTips(Modifier.padding(top = 14.dp))
                }
            }
            return@Screen
        }
        if (docs.size >= 6) item {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                placeholder = { Text("Search documents") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = Muted) },
                colors = fieldColors(), shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(),
            )
        }
        items(shown.chunked(2), key = { row -> row.first().doc.id }) { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { d ->
                    DocCard(d, Modifier.weight(1f), { onOpen(d.doc.id) }, { onShare(d) }, { onRename(d) }, { onDelete(d) })
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (shown.isEmpty()) item { Hint("No document's name has “${query.trim()}” in it.") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DocCard(d: DocWithPages, modifier: Modifier, onOpen: () -> Unit, onShare: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.clip(shape).background(CardBg).border(1.dp, Line, shape).combinedClickable(onClick = onOpen, onLongClick = { menu = true })) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.88f).background(InsetBg), contentAlignment = Alignment.Center) {
            val first = d.pages.firstOrNull()
            if (first != null) PageView(first, 360, Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp), shadow = 2.dp, stacked = d.pages.size > 1)
            else Icon(Icons.Outlined.DocumentScanner, contentDescription = null, tint = Line, modifier = Modifier.size(40.dp))
            Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                IconButton(onClick = { menu = true }) {
                    Box(Modifier.size(32.dp).clip(CircleShape).background(CardBg.copy(alpha = 0.94f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "More for ${d.doc.title}", tint = Ink, modifier = Modifier.size(20.dp))
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DocMenuItem("Share PDF", Icons.Outlined.PictureAsPdf, enabled = d.pages.isNotEmpty()) { menu = false; onShare() }
                    DocMenuItem("Rename", Icons.Outlined.DriveFileRenameOutline) { menu = false; onRename() }
                    DocMenuItem("Delete", Icons.Outlined.Delete, color = Bad) { menu = false; onDelete() }
                }
            }
        }
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(d.doc.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, lineHeight = 19.sp, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${plural(d.pages.size, "page")} · ${shortDate(d.doc.createdAt)}", fontSize = 13.sp, color = Muted, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
fun DocMenuItem(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color = Ink, enabled: Boolean = true, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(text, fontSize = 16.sp, color = if (enabled) color else Muted) },
    leadingIcon = { Icon(icon, contentDescription = null, tint = if (enabled) color else Line) },
    onClick = onClick, enabled = enabled,
)
