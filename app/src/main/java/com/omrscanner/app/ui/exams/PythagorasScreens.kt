package com.omrscanner.app.ui.exams

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.omrscanner.app.data.pythagoras.PythagorasImport
import com.omrscanner.app.data.pythagoras.SyncLink
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.data.pythagoras.normalizeServer
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.layout
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Banner
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.Field
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.SectionTitle
import com.omrscanner.app.ui.components.Tone
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.BrandSoft
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted

// Pythagoras: an exam set up from the website's own exam, by its Sync QR or by its Exam ID and token,
// and straight into scanning; or the answers of one brought into an exam already on the phone. When the
// answers can't be had (no internet, say), the sheets can be scanned first and marked when they come.
// Its results go back from the exam's page.

/** [into]: the exam on the phone the answers go into; null to set up a new exam from the website. */
@Composable
fun PythagorasScreen(vm: AppViewModel, nav: NavController, into: Long? = null) {
    val ctx = LocalContext.current
    val target = into?.let { rememberBundle(vm, it) }
    var server by rememberSaveable { mutableStateOf(host(vm.settings.pythagorasUrl)) }
    var code by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // when the answers can't be had now: the link to start with, and the paper's size until a sheet says it
    var waitLink by remember { mutableStateOf<SyncLink?>(null) }
    var questions by rememberSaveable { mutableStateOf("30") }
    var choices by rememberSaveable { mutableStateOf("4") }
    var bangla by rememberSaveable { mutableStateOf(false) }

    // the exam's page sits under the camera, so Done lands on its results
    fun openAndScan(id: Long) {
        nav.popBackStack(Routes.HOME, false)
        nav.navigate(Routes.exam(id))
        nav.navigate(Routes.scan(id))
    }

    fun start(link: SyncLink) {
        if (busy) return
        busy = true; error = null; waitLink = null
        vm.importPythagoras(
            link, into,
            opened = { id, marked ->
                busy = false
                if (into == null) openAndScan(id)
                else {
                    vm.toast(if (marked > 0) "Answers in: ${plural(marked, "sheet")} marked" else "Answers in from ${host(link.server)}")
                    nav.popBackStack()
                }
            },
            failed = { msg, canWait -> busy = false; error = msg; waitLink = link.takeIf { canWait && into == null } },
        )
    }

    val n = questions.toIntOrNull(); val o = choices.toIntOrNull()
    val later = waitLink?.let { link ->
        LaterForm(
            questions, choices, bangla,
            problem = when {
                n == null || n !in 1..100 -> "Questions: 1 to 100"
                o == null || o !in 2..6 -> "Choices: 2 to 6"
                !SheetLayout.fits(PythagorasImport.waitingExam(link, n, o, bangla, "", "").layout()) -> "Too many for one sheet: at most ${SheetLayout.maxQuestions(PythagorasImport.waitingExam(link, n, o, bangla, "", "").layout())} questions of $o choices"
                else -> null
            },
            onQuestions = { questions = it }, onChoices = { choices = it }, onBangla = { bangla = it },
            onStart = { if (n != null && o != null && !busy) { busy = true; vm.startPythagorasLater(link, n, o, bangla) { busy = false; openAndScan(it) } } },
        )
    }

    PythagorasContent(
        server, code, token, busy, error,
        onServer = { server = it; error = null },
        onCode = { code = it; error = null },
        onToken = { token = it; error = null },
        onBack = { nav.popBackStack() },
        onScanQr = {
            scanSyncQr(
                ctx,
                onLink = { link -> server = host(link.server); code = link.examCode; token = link.token; start(link) },
                onError = { error = it },
            )
        },
        onStart = {
            val site = normalizeServer(server)
            when {
                code.isBlank() || token.isBlank() -> error = "Enter the Exam ID and the token, or scan the Sync QR."
                site.isEmpty() -> error = "Enter the website, for example pythagoras.bd."
                else -> start(SyncLink(site, code.trim(), token.trim()))
            }
        },
        into = target?.exam?.title, later = later,
    )
}

/**
 * Starting an exam whose answers can't be had now: how many questions and choices the paper has, and its
 * letters. The first sheet scanned says its own layout, so a slip here is put right then.
 */
class LaterForm(
    val questions: String, val choices: String, val bangla: Boolean, val problem: String?,
    val onQuestions: (String) -> Unit, val onChoices: (String) -> Unit, val onBangla: (Boolean) -> Unit, val onStart: () -> Unit,
)

/** Reads the Sync QR with Google's code scanner (part of Play services; it needs no camera permission). */
private fun scanSyncQr(ctx: Context, onLink: (SyncLink) -> Unit, onError: (String) -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(ctx, options).startScan()
        .addOnSuccessListener { barcode ->
            val link = barcode.rawValue?.let { SyncLink.parse(it) }
            if (link != null) onLink(link) else onError("That isn't a Sync QR. Scan the one on the exam's sync card from Pythagoras.")
        }
        .addOnFailureListener { onError("The QR scanner couldn't start on this phone (it comes with Google Play services). Type the Exam ID and token instead.") }
}

/**
 * Bringing in an exam made on Pythagoras: scan its Sync QR, or type its Exam ID and token. The camera
 * opens as soon as the exam is here. With [into] (the title of an exam on the phone), only its answers,
 * marking and students come, into that exam. [later]: the answers can't be had now, so here's how to
 * scan first.
 */
@Composable
fun PythagorasContent(
    server: String, code: String, token: String, busy: Boolean, error: String?,
    onServer: (String) -> Unit, onCode: (String) -> Unit, onToken: (String) -> Unit,
    onBack: () -> Unit, onScanQr: () -> Unit, onStart: () -> Unit,
    into: String? = null, later: LaterForm? = null,
) {
    Screen(
        title = if (into != null) "Answers from Pythagoras" else "From Pythagoras", subtitle = into, onBack = onBack,
        bottom = {
            if (into != null) PrimaryButton(if (busy) "Getting the answers…" else "Get the answers", onStart, enabled = !busy, icon = Icons.Outlined.CloudDownload)
            else PrimaryButton(if (busy) "Getting the answer keys…" else "Start scanning", onStart, enabled = !busy, icon = Icons.Outlined.PhotoCamera)
        },
    ) {
        // what went wrong, and (when the answers can't be had now) scanning first, where they're seen at once
        if (error != null) item { Banner(error, Tone.BAD) }
        if (later != null) item { LaterCard(later, busy) }
        if (later == null) item {
            Hint(
                if (into != null) "Every set's answer key, the marking and the students of the website's exam come into this one, and its scanned sheets are marked at once. They must be on the website's sheet: the same questions, choices, roll and set-code grids."
                else "The exam comes with every set's answer key, its marking and the students. Then the camera opens for the sheets.",
            )
        }
        if (later != null) item { SectionTitle("Or try again") }
        item {
            AppCard(onClick = if (busy) null else onScanQr, padding = 16.dp) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(44.dp).clip(CircleShape).background(BrandSoft), contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, tint = Brand)
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text("Scan the Sync QR", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        Text("On the exam's sync card from the website", fontSize = 14.sp, color = Muted)
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = Muted)
                }
            }
        }
        item { SectionTitle("Or type them") }
        item { Field(code, onCode, "Exam ID", hint = "As on the question paper, for example MATH2026") }
        item { Field(token, onToken, "Token", hint = "Printed under the QR on the sync card") }
        item { Field(server, onServer, "Website", hint = "Where the exam was made") }
        item { Hint("Print the OMR sheets from the website or from this app: it's the same sheet.") }
    }
}

/** Scan now, get the answers later: the paper's size and letters, then the camera. */
@Composable
private fun LaterCard(f: LaterForm, busy: Boolean) {
    AppCard(padding = 16.dp) {
        Text("Scan now, get the answers later", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Text(
            "The sheets are read now and marked as soon as the answers come: open the exam when you're online and tap Get the answers.",
            fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Field(f.questions, f.onQuestions, "Questions", Modifier.weight(1f), number = true)
            Field(f.choices, f.onChoices, "Choices", Modifier.weight(1f), number = true)
        }
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("A B C D", !f.bangla, { f.onBangla(false) })
            Chip("ক খ গ ঘ", f.bangla, { f.onBangla(true) })
        }
        if (f.problem != null) Text(f.problem, color = Bad, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        SecondaryButton(
            "Scan now", f.onStart, Modifier.fillMaxWidth().padding(top = 12.dp),
            enabled = f.problem == null && !busy, icon = Icons.Outlined.PhotoCamera, color = Brand,
        )
    }
}
