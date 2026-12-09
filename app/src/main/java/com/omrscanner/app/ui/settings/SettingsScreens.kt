package com.omrscanner.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.ChoiceDialog
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.RowDivider
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SectionTitle
import com.omrscanner.app.ui.components.SettingRow
import com.omrscanner.app.ui.components.SwitchRow
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.fieldColors
import com.omrscanner.app.ui.scan.ScanBeep
import com.omrscanner.app.ui.scan.ScanSound
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Muted
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything the Settings screen shows, so it can be drawn without the phone's stored settings. */
data class SettingsState(
    val signedIn: Boolean,
    val lecturerName: String,
    val lecturerUrl: String,
    val pythagorasUrl: String,
    val school: String,
    val autoCapture: Boolean,
    val maxTilt: Int,
    val erasePct: Int,
    val bankUrl: String,
    val version: String,
    val autoTurn: Boolean = true,
    val beep: Boolean = true,
)

@Composable
fun SettingsScreen(vm: AppViewModel, nav: NavController, signIn: Boolean = false) {
    val s = vm.settings
    val ctx = LocalContext.current
    val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
    var signingIn by remember { mutableStateOf(false) }
    // the scan sounds, played in turn as they're turned on, so the teacher learns them and can set the volume; made only then
    var beep by remember { mutableStateOf<ScanBeep?>(null) }
    DisposableEffect(Unit) { onDispose { beep?.release() } }
    val scope = rememberCoroutineScope()
    SettingsContent(
        SettingsState(s.lecturerSignedIn, s.lecturerName, s.lecturerUrl, s.pythagorasUrl, s.schoolName, s.autoCapture, s.maxTilt, s.erasePct, s.bankUrl, version, s.autoTurn, s.scanBeep),
        signingIn = signingIn,
        onBack = { nav.popBackStack() },
        onSignIn = { id, password, done -> signingIn = true; vm.lecturerSignIn(id, password) { ok -> signingIn = false; done(ok) } },
        onSignOut = { vm.lecturerSignOut() },
        onLecturerUrl = { s.lecturerUrl = it },
        onPythagorasUrl = { s.pythagorasUrl = it },
        onSchool = { s.schoolName = it },
        onAutoCapture = { s.autoCapture = it },
        onMaxTilt = { s.maxTilt = it },
        onErasePct = { s.erasePct = it },
        onBankUrl = { s.bankUrl = it },
        onAutoTurn = { s.autoTurn = it },
        onBeep = { on ->
            s.scanBeep = on
            if (on) {
                val b = beep ?: ScanBeep(ctx).also { beep = it }
                scope.launch {
                    ScanSound.entries.forEachIndexed { i, sound -> if (i > 0) delay(800); b.play(sound) }
                }
            }
        },
        // sent here to sign in (to bring in a paper, or send results): back there once signed in
        startDialog = if (signIn) "signin" else null,
        onSignedIn = { if (signIn) nav.popBackStack() },
    )
}

/**
 * Settings, from the one most teachers set (the school name on the sheets) to the ones few need: how
 * scanning works, the websites exams come from, and under Advanced, the scanner's limits and addresses.
 */
@Composable
fun SettingsContent(
    state: SettingsState, signingIn: Boolean,
    onBack: () -> Unit, onSignIn: (identifier: String, password: String, done: (Boolean) -> Unit) -> Unit, onSignOut: () -> Unit,
    onLecturerUrl: (String) -> Unit, onPythagorasUrl: (String) -> Unit, onSchool: (String) -> Unit, onAutoCapture: (Boolean) -> Unit,
    onMaxTilt: (Int) -> Unit, onErasePct: (Int) -> Unit, onBankUrl: (String) -> Unit,
    startDialog: String? = null, onSignedIn: () -> Unit = {}, onAutoTurn: (Boolean) -> Unit = {}, onBeep: (Boolean) -> Unit = {},
) {
    var dialog by remember { mutableStateOf(startDialog) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    Screen(title = "Settings", onBack = onBack) {
        item { SectionTitle("Your school") }
        item { AppCard { SettingRow("School name", state.school.ifBlank { "Not set" }, { dialog = "school" }) } }
        item { Hint("Printed at the top of new OMR sheets.") }

        item { SectionTitle("Scanning") }
        item {
            AppCard {
                SwitchRow("Scan by itself", if (state.autoCapture) "Takes the photo as soon as the sheet is steady" else "You tap the round button for each sheet", state.autoCapture, onAutoCapture)
                RowDivider()
                SwitchRow(
                    "Scan sounds",
                    if (state.beep) "One beep: saved. Two beeps: scanned already. A low falling tone: something to fix. At the media volume" else "No sounds",
                    state.beep, onBeep,
                )
            }
        }

        item { SectionTitle("Documents") }
        item {
            AppCard {
                SwitchRow(
                    "Turn pages upright",
                    if (state.autoTurn) "A page scanned sideways or upside down is turned by itself" else "Pages stay the way they were scanned",
                    state.autoTurn, onAutoTurn,
                )
            }
        }

        item { SectionTitle("Websites") }
        item {
            AppCard {
                SettingRow("Pythagoras", host(state.pythagorasUrl), { dialog = "pythagoras" })
                RowDivider()
                SettingRow(
                    "Lecturer.bd",
                    if (state.signedIn) "Signed in as ${state.lecturerName}" else "Not signed in",
                    { dialog = if (state.signedIn) "signout" else "signin" },
                    valueColor = if (state.signedIn) Brand else Muted,
                )
            }
        }
        item { Hint("Exams come in from these under New exam, and their results go back to them.") }

        item {
            Column(Modifier.padding(top = 12.dp)) {
                AppCard {
                    SettingRow("Advanced", if (advanced) "Hide" else "Only if the scanner needs adjusting", { advanced = !advanced })
                    if (advanced) {
                        RowDivider()
                        SettingRow("Steepest angle", "${state.maxTilt}°: steeper photos are refused", { dialog = "tilt" })
                        RowDivider()
                        SettingRow("Rubbed-out marks", "On a question, a mark lighter than ${state.erasePct}% of the darkest one is ignored", { dialog = "erase" })
                        RowDivider()
                        SettingRow("Lecturer.bd address", state.lecturerUrl.removePrefix("https://"), { dialog = "server" })
                        if (!state.signedIn) {
                            RowDivider()
                            SettingRow("Question bank server", state.bankUrl.ifBlank { "Not set" }, { dialog = "bank" })
                        }
                    }
                }
            }
        }
        item {
            Text(
                "OMR Scanner ${state.version}", fontSize = 13.sp, color = Muted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        }
    }

    when (dialog) {
        "server" -> TextDialog("Lecturer.bd address", state.lecturerUrl, onLecturerUrl, { dialog = null }, note = "Only change this if you were told to.")
        "pythagoras" -> TextDialog("Pythagoras website", host(state.pythagorasUrl), onPythagorasUrl, { dialog = null }, label = "pythagoras.bd", note = "The website your exams are made on. An exam's QR code brings its own website, so this is only for an Exam ID you type.")
        "school" -> TextDialog("School name", state.school, onSchool, { dialog = null }, note = "Printed at the top of new OMR sheets.")
        "tilt" -> ChoiceDialog("Steepest angle", (10..40 step 5).map { it to "$it°" + if (it == 25) " (usual)" else "" }, state.maxTilt, onMaxTilt, { dialog = null }, note = "Photos taken at a steeper angle are refused, because the bubbles look squashed.")
        "erase" -> ChoiceDialog("Rubbed-out marks", (30..80 step 5).map { it to "$it%" + if (it == 55) " (usual)" else "" }, state.erasePct, onErasePct, { dialog = null }, note = "When a question has two marks and one is this much lighter, it counts as rubbed out.")
        "bank" -> TextDialog("Question bank server", state.bankUrl, onBankUrl, { dialog = null }, label = "https://…", note = "Your own server with answer keys (see the README). Leave empty if you don't have one.")
        "signin" -> LecturerSignIn(signingIn, onSignIn, close = { dialog = null }, signedIn = { dialog = null; onSignedIn() })
        "signout" -> ConfirmDialog(
            "Sign out of Lecturer.bd?", "You're signed in as ${state.lecturerName}. Your exams stay on this phone.", "Sign out",
            onSignOut, { dialog = null }, danger = false,
        )
    }
}

/** Signing in to Lecturer.bd with the teacher's own mobile number (or email) and password. */
@Composable
private fun LecturerSignIn(signingIn: Boolean, onSignIn: (String, String, (Boolean) -> Unit) -> Unit, close: () -> Unit, signedIn: () -> Unit) {
    var identifier by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val ready = identifier.isNotBlank() && password.isNotEmpty() && !signingIn
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Sign in to Lecturer.bd") },
        text = {
            Column {
                Text("To use your question papers and send the results back.", fontSize = 14.sp, color = Muted, modifier = Modifier.padding(bottom = 10.dp))
                OutlinedTextField(
                    value = identifier, onValueChange = { identifier = it }, label = { Text("Mobile number or email") }, singleLine = true,
                    colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password, onValueChange = { password = it }, label = { Text("Password") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (ready) onSignIn(identifier, password) { ok -> if (ok) { password = ""; signedIn() } } }, enabled = ready) {
                Text(if (signingIn) "Signing in…" else "Sign in", color = if (ready) Brand else Muted, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel", color = Muted) } },
    )
}
