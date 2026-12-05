package com.omrscanner.app.ui.docs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omrscanner.app.data.db.DocPageEntity
import com.omrscanner.app.docs.PageSize
import com.omrscanner.app.docs.PdfQuality
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.Field
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.RowDivider
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.SwitchRow
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.fileSize
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.PageBg

/** The PDF: its name, how sharp (with what each choice will weigh, measured), its pages, and where it goes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(vm: AppViewModel, pages: List<DocPageEntity>, defaultName: String, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var size by rememberSaveable { mutableStateOf(PageSize.A4) }
    var quality by rememberSaveable { mutableStateOf(PdfQuality.STANDARD) }
    var numbers by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf<String?>(null) }
    val sizes by produceState<Map<PdfQuality, Long>?>(null, pages, size, numbers) {
        value = null
        value = vm.estimatePdf(pages, size, numbers)
    }
    // Closing it while the PDF is being made is fine: it is still made, and shared or saved, and the toast says so.
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = PageBg) {
        ExportContent(
            pages.size, name, { name = it }, quality, { quality = it }, size, { size = it }, numbers, { numbers = it }, sizes, busy,
            onShare = { busy = "share"; vm.exportPdf(pages, name, size, quality, numbers, "share") { busy = null; close() } },
            onSave = { busy = "save"; vm.exportPdf(pages, name, size, quality, numbers, "save") { busy = null; close() } },
            onPhotos = { busy = "photos"; vm.sharePhotos(pages, name) { busy = null; close() } },
        )
    }
}

@Composable
fun ExportContent(
    pageCount: Int, name: String, onName: (String) -> Unit, quality: PdfQuality, onQuality: (PdfQuality) -> Unit,
    size: PageSize, onSize: (PageSize) -> Unit, numbers: Boolean, onNumbers: (Boolean) -> Unit,
    sizes: Map<PdfQuality, Long>?, busy: String?, onShare: () -> Unit, onSave: () -> Unit, onPhotos: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column {
            Text("Share as PDF", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(plural(pageCount, "page"), fontSize = 14.sp, color = Muted)
        }
        Field(name, onName, "File name")
        Label("Quality")
        AppCard {
            PdfQuality.entries.forEachIndexed { i, q ->
                if (i > 0) RowDivider()
                QualityRow(q, q == quality, sizes?.get(q), measuring = sizes == null) { onQuality(q) }
            }
        }
        Label("Page size")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { PageSize.entries.forEach { Chip(it.label, size == it, { onSize(it) }) } }
        AppCard { SwitchRow("Page numbers", "Small, at the foot of each page", numbers, onNumbers) }
        PrimaryButton(if (busy == "share") "Making the PDF…" else "Share PDF", onShare, enabled = busy == null, icon = Icons.Outlined.Share)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryButton(if (busy == "save") "Saving…" else "Save", onSave, Modifier.weight(1f), enabled = busy == null, icon = Icons.Outlined.Download)
            SecondaryButton(if (busy == "photos") "Making…" else "As photos", onPhotos, Modifier.weight(1f), enabled = busy == null, icon = Icons.Outlined.Image)
        }
    }
}

@Composable
private fun Label(text: String) = Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.padding(start = 4.dp, top = 4.dp))

/** A quality: what it is for, and what the PDF will weigh at it (a spinner while that is being measured). */
@Composable
private fun QualityRow(q: PdfQuality, selected: Boolean, bytes: Long?, measuring: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 64.dp).padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = Brand), modifier = Modifier.padding(horizontal = 8.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(q.label, fontSize = 16.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, color = Ink)
            Text(q.hint, fontSize = 14.sp, color = Muted)
        }
        if (measuring) CircularProgressIndicator(Modifier.size(16.dp), color = Muted, strokeWidth = 2.dp)
        else if (bytes != null) Text("≈ " + fileSize(bytes), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (selected) Brand else Muted)
    }
}
