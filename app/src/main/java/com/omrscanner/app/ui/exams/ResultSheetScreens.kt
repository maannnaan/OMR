package com.omrscanner.app.ui.exams

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ResultSheet
import com.omrscanner.app.data.ResultSheetPdf
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Banner
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.RowDivider
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.SettingRow
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.FieldLine
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Muted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ── The result sheet: everyone's marks and positions, as a PDF ──

@Composable
fun ResultSheetScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    val ctx = LocalContext.current
    val settings = vm.settings
    // the sheet's table is in English, so its date is too
    val today = remember { SimpleDateFormat("d MMM yyyy", Locale.ENGLISH).format(Date()) }
    val byPosition = settings.resultByPosition
    val heading = settings.resultHeading
    val sheet = remember(b, byPosition, heading) { ResultSheet.of(b, byPosition, heading, today) }
    ResultSheetContent(
        b, sheet, byPosition, page = { rememberResultPage(sheet, it) },
        onBack = { nav.popBackStack() },
        onOrder = { settings.resultByPosition = it },
        onHeading = { settings.resultHeading = it },
        onCheck = { b.sheets.sortedBy { it.scannedAt }.firstOrNull { b.needsCheck(it) }?.let { nav.navigate(Routes.review(id, it.id)) } },
        onSave = { vm.saveResultSheet(sheet) },
        onPrint = { vm.printResultSheet(ctx, sheet) },
        onShare = { vm.shareResultSheet(sheet) },
    )
}

/** Page [page] of the result sheet as it prints, drawn in the background; the last drawing stays until the next is ready. */
@Composable
private fun rememberResultPage(sheet: ResultSheet, page: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, sheet, page) {
        value = withContext(Dispatchers.Default) { ResultSheetPdf.preview(sheet, 1000, page).asImageBitmap() }
    }
    return image
}

/**
 * The result sheet before it's shared or printed: its pages (swipe for the next), then how it's ordered and the
 * heading at its top. [page] draws one page. Sheets still waiting for their answer key aren't on it, and a
 * banner points to any sheet that needs a look, since its marks may change.
 */
@Composable
fun ResultSheetContent(
    b: ExamBundle, sheet: ResultSheet, byPosition: Boolean, page: @Composable (Int) -> ImageBitmap?,
    onBack: () -> Unit, onOrder: (Boolean) -> Unit, onHeading: (String) -> Unit, onCheck: () -> Unit,
    onSave: () -> Unit, onPrint: () -> Unit, onShare: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    val ready = sheet.lines.isNotEmpty()
    val pages = sheet.pages.size
    val left = b.sheets.size - sheet.lines.size

    Screen(
        title = "Result sheet", subtitle = b.exam.title, onBack = onBack,
        actions = {
            IconButton(onClick = onSave, enabled = ready) {
                Icon(Icons.Outlined.Download, contentDescription = "Save to Downloads", tint = if (ready) Ink else Muted)
            }
        },
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Print", onPrint, Modifier.weight(1f), enabled = ready, icon = Icons.Outlined.Print)
                PrimaryButton("Share", onShare, Modifier.weight(1.6f), enabled = ready, icon = Icons.Outlined.Share)
            }
        },
    ) {
        if (b.reviewCount > 0) item {
            Banner(
                "${plural(b.reviewCount, "sheet")} need${if (b.reviewCount == 1) "s" else ""} a look before the marks are final.",
                action = "Check", onAction = onCheck,
            )
        }
        item { Pages(pages, page) }
        item {
            Hint(
                when {
                    !ready -> "No sheet is marked yet, so the result sheet is empty."
                    pages == 1 -> "${plural(sheet.lines.size, "student")} on one A4 page."
                    else -> "${plural(sheet.lines.size, "student")} on $pages A4 pages. Swipe to see each."
                },
            )
        }
        item {
            AppCard {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp)) {
                    Text("Order", fontSize = 16.sp, color = Ink)
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("By roll", !byPosition, { onOrder(false) }, Modifier.weight(1f))
                        Chip("By position", byPosition, { onOrder(true) }, Modifier.weight(1f))
                    }
                }
                RowDivider()
                SettingRow("Heading", sheet.heading, { editing = true })
            }
        }
        if (left > 0) item {
            // a sheet can't be marked while its answer key isn't in, or while its set code matches no key
            val waiting = b.waitingCount
            val unset = left - waiting
            fun isnt(n: Int) = if (n == 1) "isn't" else "aren't"
            Hint(
                listOfNotNull(
                    if (waiting > 0) "${plural(waiting, "sheet")} ${isnt(waiting)} on it yet: ${if (waiting == 1) "it's" else "they're"} waiting for the answer key." else null,
                    if (unset > 0) "${plural(unset, "sheet")} ${isnt(unset)} on it yet: ${if (unset == 1) "its" else "their"} set code needs a check." else null,
                ).joinToString(" "),
            )
        }
    }

    if (editing) TextDialog(
        "Heading", sheet.heading, onHeading, { editing = false },
        note = "Printed at the top of every result sheet, above the exam's name. Leave it empty for ${ResultSheet.HEADING}.",
    )
}

/** The pages on a grey tray, the next one peeking in at the side, and a dot for each page under them. */
@Composable
private fun Pages(count: Int, page: @Composable (Int) -> ImageBitmap?) {
    val pager = rememberPagerState { count }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(InsetBg).padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        HorizontalPager(pager, contentPadding = PaddingValues(horizontal = 32.dp), pageSpacing = 16.dp) { p ->
            PaperPage(page(p), "Page ${p + 1} of the result sheet", Modifier.fillMaxWidth().padding(vertical = 4.dp))
        }
        if (count > 1) Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(count) { i ->
                val on = i == pager.currentPage
                Box(Modifier.size(if (on) 8.dp else 6.dp).clip(CircleShape).background(if (on) Brand else FieldLine))
            }
        }
    }
}
