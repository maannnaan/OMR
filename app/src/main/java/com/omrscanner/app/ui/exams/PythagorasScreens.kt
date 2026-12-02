package com.omrscanner.app.ui.exams

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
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
import com.omrscanner.app.data.pythagoras.SyncLink
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.data.pythagoras.normalizeServer
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Banner
import com.omrscanner.app.ui.components.Field
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SectionTitle
import com.omrscanner.app.ui.components.Tone
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.BrandSoft
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted

// Pythagoras: an exam set up from the website's own exam, by its Sync QR or by its Exam ID and token,
// and straight into scanning. Its results go back from the exam's page.

@Composable
fun PythagorasScreen(vm: AppViewModel, nav: NavController) {
    val ctx = LocalContext.current
    var server by rememberSaveable { mutableStateOf(host(vm.settings.pythagorasUrl)) }
    var code by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun start(link: SyncLink) {
        if (busy) return
        busy = true; error = null
        vm.importPythagoras(
            link,
            opened = { id ->
                busy = false
                // the exam's page sits under the camera, so Done lands on its results
                nav.popBackStack(Routes.HOME, false)
                nav.navigate(Routes.exam(id))
                nav.navigate(Routes.scan(id))
            },
            failed = { busy = false; error = it },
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
    )
}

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
 * opens as soon as the exam is here.
 */
@Composable
fun PythagorasContent(
    server: String, code: String, token: String, busy: Boolean, error: String?,
    onServer: (String) -> Unit, onCode: (String) -> Unit, onToken: (String) -> Unit,
    onBack: () -> Unit, onScanQr: () -> Unit, onStart: () -> Unit,
) {
    Screen(
        title = "From Pythagoras", onBack = onBack,
        bottom = { PrimaryButton(if (busy) "Getting the answer keys…" else "Start scanning", onStart, enabled = !busy, icon = Icons.Outlined.PhotoCamera) },
    ) {
        item { Hint("The exam comes with every set's answer key, its marking and the students. Then the camera opens for the sheets.") }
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
        if (error != null) item { Banner(error, Tone.BAD) }
        item { Hint("Print the OMR sheets from the website or from this app: it's the same sheet.") }
    }
}
