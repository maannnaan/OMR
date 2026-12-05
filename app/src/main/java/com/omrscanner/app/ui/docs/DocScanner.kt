package com.omrscanner.app.ui.docs

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import com.omrscanner.app.ui.AppViewModel

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** What the scanner is opened for, and so how many pictures it may take: new pages, an ID card (front and back), or one page again. */
enum class ScanKind(val limit: Int) { PAGES(50), ID_CARD(2), ONE_PAGE(1) }

/**
 * Google's ML Kit document scanner: live edge detection, auto-capture, crop handles and perspective correction,
 * all on the phone (and pictures from the gallery). Returns a launcher; [onPages] gets the pictures taken and
 * what they were taken for.
 */
@Composable
fun rememberDocumentScanner(vm: AppViewModel, onPages: (uris: List<Uri>, kind: ScanKind) -> Unit): (ScanKind) -> Unit {
    val ctx = LocalContext.current
    var kind by rememberSaveable { mutableStateOf(ScanKind.PAGES) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val result = GmsDocumentScanningResult.fromActivityResultIntent(res.data)
            onPages(result?.pages?.map { it.imageUri }.orEmpty(), kind)
        }
    }
    return { k ->
        kind = k
        val options = GmsDocumentScannerOptions.Builder()
            .setGalleryImportAllowed(true)
            .setPageLimit(k.limit)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .build()
        val activity = ctx.findActivity()
        if (activity == null) vm.toast("Scanner unavailable")
        else GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
            .addOnSuccessListener { launcher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { vm.toast("Document scanner unavailable: ${it.message}") }
    }
}
