package com.omrscanner.app.ui.scan

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavController
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.omr.Grading
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Layout
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.OmrDetector
import com.omrscanner.app.omr.OmrReader
import com.omrscanner.app.omr.SheetCode
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.toUprightGray
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.docs.findActivity
import com.omrscanner.app.ui.exams.rememberBundle
import com.omrscanner.app.ui.exams.scannedText
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.Warn
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Runs on the camera's analysis thread: find the sheet → wait until it's steady → read it. After a read
 * it waits for the sheet to leave the frame before reading again, so a stack can be flipped through.
 * A sheet the reader refuses isn't saved: the reason shows until it reads, or the sheet leaves the frame.
 * While [paused] (a sheet read is waiting for the teacher) it keeps finding sheets but reads none.
 */
private class ScanEngine {
    private val main = Handler(Looper.getMainLooper())

    // set from the UI thread
    @Volatile var layout: Layout? = null
    @Volatile var auto = true
    @Volatile var maxTilt = 25
    @Volatile var eraseRatio = 0.55
    @Volatile var captureRequested = false
    @Volatile var paused = false
    /** A sheet is being saved: none is read till it is in. */
    @Volatile var busy = false
    /** The sheet in view is to be read again, without first leaving the frame. */
    @Volatile var readAgain = false
    var onRead: (OmrReader.Result) -> Unit = {}
    /** A sheet refused as printed for another layout, with the layout its code says (called on the main thread). */
    var onOtherLayout: (SheetCode.Read) -> Unit = {}

    // what the screen shows; written on the main thread only
    var corners by mutableStateOf<List<Offset>?>(null)
    var frame by mutableStateOf(Size(1, 1))
    var phase by mutableStateOf(ScanPhase.LOOKING)
    /** How near the sheet in view is to being read, 0 to 1: the steady frames auto-capture waits for, so far. */
    var progress by mutableFloatStateOf(0f)
    var status by mutableStateOf(LOOKING)
    /**
     * How the screen took the sheet last read ([onRead] says, main thread only), shown while it's still in view
     * or held: emerald saved, violet scanned already, red something to put right; and what the status says.
     */
    var verdict = ScanPhase.READ
    var says = NEXT

    private var last: OmrDetector.Detection? = null
    private var steady = 0
    private var missing = 0
    private var waitForRemoval = false
    /** Why the sheet in view wasn't read, until it reads or leaves the frame. */
    private var refused: String? = null

    fun analyze(img: ImageProxy) {
        try {
            val lay = layout ?: return
            if (readAgain) { readAgain = false; waitForRemoval = false; refused = null; steady = 0 }
            val gray = img.toUprightGray()
            val det = OmrDetector.detect(gray)
            val steep = det != null && det.tilt > maxTilt
            if (det == null) { missing++; steady = 0; if (missing > 4) { waitForRemoval = false; refused = null } }
            else { missing = 0; steady = if (OmrDetector.isSteady(det, last)) steady + 1 else 0 }
            last = det

            if (paused) captureRequested = false
            val wantRead = det != null && !steep && !waitForRemoval && !paused && !busy && ((auto && steady >= STEADY) || captureRequested)
            var result: OmrReader.Result? = null
            var printedFor: SheetCode.Read? = null
            if (wantRead) {
                captureRequested = false
                when (val out = OmrReader.read(gray, det!!, lay, eraseRatio)) {
                    is OmrReader.Outcome.Read -> { result = out.result; waitForRemoval = true; refused = null }
                    is OmrReader.Outcome.Refused -> { refused = out.reason; printedFor = out.printedFor }
                }
                steady = 0
            } else if (captureRequested && (det == null || steep)) {
                captureRequested = false
                main.post { status = if (det == null) "No sheet found yet" else FLATTER }
            }
            val fw = gray.cols(); val fh = gray.rows()
            gray.release()

            val pts = det?.corners?.map { Offset(it.x.toFloat(), it.y.toFloat()) }
            val why = refused
            val stillFor = steady
            main.post {
                frame = Size(fw, fh); corners = pts
                progress = 0f
                // the screen takes the sheet first, so the colour it gives shows at once
                if (result != null) onRead(result)
                when {
                    paused || result != null || (waitForRemoval && det != null) -> { phase = verdict; progress = 1f; status = says }
                    det == null -> { phase = ScanPhase.LOOKING; status = if (waitForRemoval) says else why ?: LOOKING }
                    why != null -> { phase = ScanPhase.PROBLEM; status = why }
                    steep -> { phase = ScanPhase.PROBLEM; status = FLATTER }
                    auto -> { phase = ScanPhase.FOUND; progress = (stillFor / STEADY.toFloat()).coerceIn(0f, 1f); status = "Hold still…" }
                    else -> { phase = ScanPhase.FOUND; status = "Tap the round button" }
                }
                printedFor?.let(onOtherLayout)
            }
        } catch (e: Exception) {
            Log.e("OmrScan", "analysis failed", e)
        } finally {
            img.close()
        }
    }

    companion object {
        /** Steady frames in a row before a sheet is read by itself. */
        const val STEADY = 6
        const val LOOKING = "Fit the whole sheet in the frame"
        const val NEXT = "Done! Put the next sheet"
        const val FLATTER = "Hold the phone flatter"
        const val AGAIN = "Scanned already · put the next sheet"
        const val AGAIN_HELD = "Scanned already · choose below"
        const val FIX = "Fix this sheet below"
        const val NOT_SAVED = "Not saved · put the next sheet"
    }
}

/**
 * What the scan screen says about the sheet it just read: its marks at once when the answer key is in, or
 * [waiting], saved to be marked when the key comes. [flag]: something to look at; [note]: what was done with it;
 * [action]: a button on the card.
 */
data class ScanResultUi(val name: String, val detail: String, val score: String, val flag: String?, val waiting: Boolean = false, val note: String? = null, val action: String? = null)

/** The card for sheet [s], read with [marks], as exam [b] stands. */
private fun resultCard(b: ExamBundle, s: SheetEntity, marks: List<Mark>): ScanResultUi {
    val student = b.student(s.roll)
    val twoAnswers = Grading.doubles(marks)
    // marked as it's scanned when the answer key is in; otherwise kept, to be marked when it comes
    val waiting = b.waiting(s)
    return ScanResultUi(
        name = student?.name?.ifBlank { "Roll ${student.roll}" } ?: "Unknown student",
        detail = listOfNotNull("Roll ${s.roll}".takeIf { b.exam.rollDigits > 0 }, "Set ${s.setCode}".takeIf { b.exam.setCode }).joinToString(" · "),
        score = if (waiting) "Saved" else b.scoreText(b.points(marks, b.key(s.setCode))),
        waiting = waiting,
        flag = when {
            b.exam.rollDigits > 0 && student == null -> "Check the roll later"
            b.exam.setCode && !b.noKey && b.key(s.setCode) == null -> "Check the set later"
            b.sheetWithRoll(s.roll, except = s.id) != null -> "Another sheet has this roll"
            // left with two answers ("Neither") on the panel, the sheet is checked: nothing more to say
            b.exam.doubleRule == "review" && twoAnswers > 0 && !s.approved -> "${plural(twoAnswers, "question")} with two answers"
            else -> null
        },
    )
}

/**
 * The camera for an exam's sheets. With [replace], it reads that one sheet again: the new reading takes the
 * old one's place, and the screen closes.
 *
 * Otherwise each sheet read is checked before it's saved. One scanned already (the same roll, set and answers)
 * isn't saved again. One whose roll or set is wrong, whose roll another sheet has, or (on an exam whose teacher
 * chooses on each sheet) with a question with two answers filled, is held while the teacher still has it in
 * hand: the panel shows what's wrong as they put it right. No two sheets share a roll: for one that's taken, the
 * panel offers to replace the earlier scan (the same student) or to change the roll (another student), and
 * nothing saves it beside the earlier one. The whole screen says how a sheet went: a flash of emerald, saved;
 * violet, the same sheet scanned again; red, something to put right below. Each sounds different, too: one
 * beep, two beeps, a falling tone.
 *
 * With [key], it reads a sheet the teacher filled in with the right answers as the answer key: the card says what
 * it read and which set it's for, and nothing is saved as a student's sheet.
 */
@Composable
fun OmrScanScreen(vm: AppViewModel, nav: NavController, examId: Long, replace: Long? = null, key: Boolean = false) {
    val stored = rememberBundle(vm, examId) ?: return
    // sheets saved here: the exam's list has them a moment later, and the same sheet shown again in that moment is still known
    var recent by remember { mutableStateOf<List<SheetEntity>>(emptyList()) }
    val b = remember(stored, recent) {
        val extra = recent.filter { r -> stored.sheets.none { it.id == r.id } }
        if (extra.isEmpty()) stored else stored.copy(sheets = stored.sheets + extra)
    }
    val old = replace?.let { id -> b.sheets.firstOrNull { it.id == id } }
    var replaced by remember { mutableStateOf(false) }
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) askPermission.launch(Manifest.permission.CAMERA) }

    val engine = remember { ScanEngine() }
    val bundle by rememberUpdatedState(b)
    var last by remember { mutableStateOf<ScanResultUi?>(null) }

    engine.layout = b.layout
    engine.auto = vm.settings.autoCapture
    engine.maxTilt = vm.settings.maxTilt
    engine.eraseRatio = vm.settings.erasePct / 100.0
    // An exam started before its answers came had its sheet guessed: the first sheet scanned says what it is.
    engine.onOtherLayout = { read ->
        val bb = bundle
        if (old == null && bb.fromPythagoras && bb.noKey && bb.sheets.isEmpty()) vm.takeSheetLayout(bb.exam, read)
    }
    // a sheet read but not saved yet, with its roll, its set and the answers to questions with two filled as the
    // teacher is putting them right; red (something to put right) or violet (scanned already)
    var held by remember { mutableStateOf<OmrReader.Result?>(null) }
    var heldRoll by remember { mutableStateOf("") }
    var heldSet by remember { mutableStateOf("") }
    var heldPicks by remember { mutableStateOf(emptyMap<Int, Int>()) }
    var heldLook by remember { mutableStateOf(ScanPhase.FIX) }
    // the held sheet's copy saved before to check, its roll or set still wrong: the sheet is put right in its place
    var heldEarlier by remember { mutableStateOf<SheetEntity?>(null) }
    // on an exam without a roll, the sheet saved before that the held one most likely is, scanned again (see twinOf)
    var heldTwin by remember { mutableStateOf<SheetEntity?>(null) }
    // a sheet not saved as one scanned already, kept in case the teacher says it's another
    var skipped by remember { mutableStateOf<OmrReader.Result?>(null) }
    // sheets being saved: nothing more is read until they're in, so the same sheet shown again meanwhile is known
    var saving by remember { mutableIntStateOf(0) }
    // a key sheet read, held for the teacher, and the set it's for (at first, the one read)
    var keyRead by remember { mutableStateOf<KeyRead?>(null) }
    var keySet by remember { mutableStateOf<String?>(null) }
    engine.paused = held != null || keyRead != null
    engine.busy = saving > 0
    // a sheet just read: the frame over the camera marks it once with a sign, a tick (saved), a round arrow (scanned
    // already) or a cross (something to put right)
    var pulse by remember { mutableStateOf<ScanPulse?>(null) }
    fun mark(kind: ScanPulse.Kind) { pulse = ScanPulse((pulse?.id ?: 0) + 1, kind) }
    // a sound for each way a sheet goes: one beep saved, two beeps scanned already, a falling tone to put right
    val beep = remember { ScanBeep(ctx) }
    DisposableEffect(Unit) { onDispose { beep.release() } }
    fun sound(s: ScanSound) { if (vm.settings.scanBeep) beep.play(s) }
    // while scanning, the volume keys set the sounds' volume (the media volume), not the ringer's
    DisposableEffect(Unit) {
        val act = ctx.findActivity()
        val was = act?.volumeControlStream
        act?.volumeControlStream = AudioManager.STREAM_MUSIC
        onDispose { if (act != null && was != null) act.volumeControlStream = was }
    }
    LaunchedEffect(Unit) {
        val media = runCatching { ctx.getSystemService(AudioManager::class.java)?.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        if (vm.settings.scanBeep && media == 0) vm.toast("The media volume is off: turn it up to hear the scan sounds")
    }
    // the held sheet's roll field opens with the keyboard: the teacher said it's another student's
    var typeRoll by remember { mutableStateOf(false) }
    /** How the screen takes the sheet just read, while it's in view or held: its colour, and what the status says. */
    fun verdict(look: ScanPhase, says: String) { engine.verdict = look; engine.says = says }

    /**
     * Saves sheet [r] under [roll] and [set] ([replacing]: the same student's earlier scan; [from]: another
     * student's sheet saved with this roll, listed to check); [clean]: read with nothing to check, so it beeps;
     * [approved]: checked by the teacher here, so it isn't listed to check; [note]: what the card says it did.
     */
    fun save(
        r: OmrReader.Result, roll: String, set: String, replacing: SheetEntity? = null, clean: Boolean = false, approved: Boolean = false,
        from: SheetEntity? = null, note: String? = null,
    ) {
        held = null; heldEarlier = null; heldTwin = null; engine.paused = false
        verdict(ScanPhase.READ, ScanEngine.NEXT)
        saving++; engine.busy = true
        vm.saveScan(examId, r, roll, set, replacing, approved, from) { s ->
            if (s != null) {
                recent = recent.filter { it.id != s.id } + s
                val said = note ?: when {
                    replacing != null -> "Replaced the earlier scan"
                    from != null -> "The other sheet with roll $roll is listed to check"
                    else -> null
                }
                last = resultCard(bundle, s, r.marks).copy(note = said)
                mark(ScanPulse.Kind.SAVED)
                if (clean) sound(ScanSound.SAVED)
            }
            saving--; engine.busy = saving > 0
        }
    }
    // the held sheet with the answers the teacher chose for questions with two filled
    fun picked(r: OmrReader.Result) = r.copy(marks = withPicks(r.marks, heldPicks))
    // the held sheet saved as it stands, its roll and set as far as they're right, for the exam to list it to
    // check: never under a roll another sheet has, and in place of its own copy saved before to check, never beside
    // it. False when it can't be kept so.
    fun keepHeld(): Boolean {
        val r = held ?: return true
        val bb = bundle
        val roll = bb.rollToKeep(heldRoll, r.roll)
        if (heldTwin != null || bb.rollTaken(roll, except = heldEarlier?.id) != null) return false
        save(picked(r), roll, heldSet.takeIf { bb.setOk(it) } ?: r.set, replacing = heldEarlier)
        return true
    }
    // the held sheet left unsaved, still in view: the frame goes back to plain until the next sheet (a copy saved
    // before to check stays as it was)
    fun dropHeld() { held = null; heldEarlier = null; heldTwin = null; engine.paused = false; verdict(ScanPhase.LOOKING, ScanEngine.NOT_SAVED) }
    // going back, or closing the scanner, with a sheet held: kept to check later, or, if its roll is another
    // sheet's (two sheets never share a roll) or it's most likely a sheet saved before, not saved, and the teacher is told
    fun leaveHeld() {
        val r = held ?: return
        val twin = heldTwin
        if (keepHeld()) return
        val roll = bundle.rollToKeep(heldRoll, r.roll)
        dropHeld()
        vm.toast(if (twin != null) "Not saved: it's like a sheet scanned already" else "Not saved: roll $roll is scanned already")
    }
    BackHandler(enabled = held != null) { leaveHeld() }
    // saved at once when its roll and set are right, the roll is no other sheet's and it has no two answers to
    // choose between (see savesAsRead); otherwise held for the teacher, the screen red (something to put right)
    // or violet (the same sheet scanned again). [another]: the teacher says it's another student's sheet, so the
    // roll starts empty, to be typed. [earlier]: this same sheet, saved before to check with its roll or set still
    // wrong: it's put right in that copy's place, never saved beside it. [twin]: on an exam without a roll, the
    // sheet saved before that this one most likely is: violet, asked about rather than saved beside it.
    fun take(r: OmrReader.Result, another: Boolean = false, earlier: SheetEntity? = null, twin: SheetEntity? = null) {
        val bb = bundle
        val read = SheetRead.of(r)
        if (!another && twin == null && savesAsRead(bb, read, earlier?.id)) {
            save(r, r.roll, r.set, replacing = earlier, clean = true)
        } else {
            heldRoll = if (!another && r.roll.all(Char::isDigit)) r.roll else ""
            heldSet = if (bb.setOk(r.set)) r.set else ""
            heldPicks = emptyMap()
            heldEarlier = earlier
            heldTwin = twin
            heldLook = when {
                another -> ScanPhase.FIX
                twin != null -> ScanPhase.AGAIN
                else -> heldLookOf(bb, read, except = earlier?.id)
            }
            verdict(heldLook, if (heldLook == ScanPhase.AGAIN) ScanEngine.AGAIN_HELD else ScanEngine.FIX)
            // the sound and the sign of what the camera found (a cross, or the round arrow); none for the teacher's
            // own tap (another student's)
            if (!another) {
                sound(if (heldLook == ScanPhase.AGAIN) ScanSound.AGAIN else ScanSound.FIX)
                mark(if (heldLook == ScanPhase.AGAIN) ScanPulse.Kind.AGAIN else ScanPulse.Kind.FIX)
            }
            typeRoll = another
            held = r; engine.paused = true; last = null
        }
    }

    // the same sheet scanned again, not saved again: its earlier scan's card, violet, two beeps. The card offers to
    // type the right roll (another student's sheet with this one filled in), or with no roll, to save it. [note]:
    // answers the earlier scan has that this reading missed
    fun showAgain(s: SheetEntity, r: OmrReader.Result, note: String? = null) {
        val bb = bundle
        skipped = r
        val action = if (bb.exam.rollDigits > 0) "It's another student's" else "Save anyway"
        last = resultCard(bb, s, bb.marks(s)).copy(flag = "Scanned already · not saved again", note = note, action = action)
        verdict(ScanPhase.AGAIN, ScanEngine.AGAIN)
        sound(ScanSound.AGAIN)
        mark(ScanPulse.Kind.AGAIN)
    }

    // the key sheet read, used as set [set]'s answers: the tick, then back to the key, on that set, when it has gaps
    // to tap in or every set has answers now; otherwise on to the next set's sheet
    fun useKey(kr: KeyRead, set: String) {
        val bb = bundle
        vm.saveKey(examId, set, kr.answers, source = KEY_SCANNED)
        keyRead = null; engine.paused = false
        mark(ScanPulse.Kind.SAVED)
        sound(ScanSound.SAVED)
        // sheets scanned before the key, marked by it now
        val after = bb.copy(keyRows = bb.keyRows.filter { it.setCode != set } + AnswerKeyEntity(examId, set, KeyCodec.encode(kr.answers), KEY_SCANNED))
        val marked = bb.sheets.count { bb.waiting(it) && !after.waiting(it) }
        if (marked > 0) vm.toast("${plural(marked, "sheet")} marked with the new key")
        // the answer key screen shows this set when the scanner closes
        nav.previousBackStackEntry?.savedStateHandle?.set(KEY_SET, set)
        val done = if (bb.exam.setCode) "Set $set's answers are in" else "The answers are in"
        val more = bb.exam.setCode && bb.sets.any { s -> s != set && bb.key(s)?.none { it >= 0 } != false }
        if (kr.count < bb.n || !more) {
            verdict(ScanPhase.READ, done)
            scope.launch {
                val here = nav.currentBackStackEntry
                delay(700)
                if (nav.currentBackStackEntry == here) nav.popBackStack()
            }
        } else verdict(ScanPhase.READ, "$done · put the next set's sheet")
    }
    // the key sheet read again, still in view or another put in its place
    fun keyAgain() {
        keyRead = null; engine.paused = false; engine.readAgain = true
        verdict(ScanPhase.LOOKING, ScanEngine.LOOKING)
    }

    engine.onRead = { r ->
        if (key) {
            if (keyRead == null) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                val kr = keyFromRead(bundle, SheetRead.of(r))
                keyRead = kr; keySet = kr.set; engine.paused = true
                verdict(ScanPhase.FOUND, "Check the key below")
            }
        } else if (replace != null) scope.launch {
            if (old == null || replaced) return@launch   // one read replaces the sheet, then the screen closes
            replaced = true
            // the roll and set as read now; but read as before, they stay as the teacher may have put them right, and
            // a right one is never swapped for one that isn't (a digit not read, a set the exam doesn't have) or for
            // a roll another sheet has
            val bb0 = bundle
            val roll = when {
                r.roll == old.rollRead || bb0.rollTaken(r.roll, except = old.id) != null -> old.roll
                !bb0.rollOk(r.roll) && bb0.rollOk(old.roll) -> old.roll
                else -> r.roll
            }
            val set = if (r.set == old.setRead || (!bb0.setOk(r.set) && bb0.setOk(old.setCode))) old.setCode else r.set
            val saved = vm.rescan(old, r, roll, set)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            mark(ScanPulse.Kind.SAVED)
            sound(ScanSound.SAVED)
            val bb = bundle
            val score = bb.scoreText(bb.points(r.marks, bb.key(saved.setCode)))
            vm.toast(if (bb.waiting(saved)) "Scanned again: marked once the answer key is in" else "Scanned again: $score")
            // the check drawn on the sheet, then back: unless the teacher has gone back already
            val here = nav.currentBackStackEntry
            delay(700)
            if (nav.currentBackStackEntry == here) nav.popBackStack()
        } else if (held == null) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            val bb = bundle
            val read = SheetRead.of(r)
            // the same roll, set and answers: shown again, not saved again. Two students' sheets look like this
            // only when one has another's roll filled in, or there's no roll to tell them apart (both full marks,
            // say): the card offers to type the right roll, or with no roll, to save it. One saved before to check
            // whose roll or set is still wrong is held instead, to put right in that copy's place
            val again = bb.alreadyScanned(r.roll, r.set, r.marks)
            val shown = again?.takeIf { rollAndSetRight(bb, it) }
            // otherwise the same student's sheet with a light mark read on one scan only: the fuller reading wins,
            // without asking (see rescanOf); on an exam without a roll, nearly the same answers are asked about
            val settled = if (again == null) rescanOf(bb, read) else null
            skipped = null
            when {
                shown != null -> showAgain(shown, r)
                settled is Rescan.Keep -> showAgain(settled.sheet, r, settled.note())
                settled is Rescan.Replace -> settled.sheet.let { s ->
                    save(r.copy(marks = keepFixed(r.marks, bb.marks(s))), s.roll, s.setCode, replacing = s, clean = true, approved = s.approved, note = settled.note())
                }
                again == null -> take(r, twin = twinOf(bb, read))
                else -> take(r, earlier = again)
            }
        }
    }

    if (!granted) {
        Column(Modifier.fillMaxSize().background(Ink).statusBarsPadding().navigationBarsPadding().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Outlined.PhotoCamera, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
            Text("The camera is needed to scan OMR sheets.", color = Color.White, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp, bottom = 24.dp))
            PrimaryButton("Allow the camera", { askPermission.launch(Manifest.permission.CAMERA) })
            TextButton(onClick = { nav.popBackStack() }, modifier = Modifier.padding(top = 8.dp)) { Text("Back", color = Color.White, fontSize = 16.sp) }
        }
        return
    }

    // the words and buttons turn to read upright however the phone is held
    val turn = rememberOverlayTurn()
    val previewView = remember { PreviewView(ctx).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(owner) {
        val future = ProcessCameraProvider.getInstance(ctx)
        val executor = Executors.newSingleThreadExecutor()
        val selector = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY)
            .setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
            .build()
        future.addListener({
            val provider = future.get()
            val preview = Preview.Builder().setResolutionSelector(selector).build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            val analysis = ImageAnalysis.Builder().setResolutionSelector(selector).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(executor) { engine.analyze(it) }
            provider.unbindAll()
            provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
        }, ContextCompat.getMainExecutor(ctx))
        onDispose {
            runCatching { future.get().unbindAll() }
            executor.shutdown()
        }
    }

    ScanOverlay(
        title = when {
            key -> "Scan the answer key"
            old != null -> "Scan again: ${b.nameOf(old)}"
            else -> b.exam.title
        },
        // on a Pythagoras exam, how many of them are on the website already: they go up by themselves
        count = when {
            key -> keyCount(b)
            old != null -> "Its new reading replaces the old one"
            else -> b.scannedText() + when {
                b.noKey -> " · no answer key yet"
                b.fromPythagoras -> " · ${b.uploadedCount} on Pythagoras"
                else -> ""
            }
        },
        status = engine.status, phase = engine.phase, corners = engine.corners, frame = engine.frame,
        result = last, sheetFound = engine.corners != null, progress = engine.progress, pulse = pulse,
        onClose = { leaveHeld(); nav.popBackStack() },
        onShutter = { engine.captureRequested = true },
        guide = SheetLayout(b.layout).frameAspect,
        turn = turn,
        onResultAction = { skipped?.let { r -> skipped = null; last = null; take(r, another = bundle.exam.rollDigits > 0) } },
        check = if (key) keyRead?.let { kr ->
            { KeyCard(b, kr, keySet, onSet = { keySet = it }, onUse = { keySet?.let { useKey(kr, it) } }, onAgain = { keyAgain() }) }
        } else held?.let { r ->
            {
                // a question left with two answers ("Neither") leaves the sheet checked here, so it isn't listed to check
                val checked = heldPicks.containsValue(NEITHER)
                // this sheet's copy saved before to check: saving puts it right
                val copy = heldEarlier
                SheetCheckPanel(
                    b, SheetRead.of(r), heldRoll, heldSet, onRoll = { heldRoll = it }, onSet = { heldSet = it },
                    onSave = { save(picked(r), heldRoll, heldSet, replacing = copy, approved = checked) },
                    // the sheet with that roll is this student's earlier scan: this one takes its place, and the copy
                    // saved to check goes, so the sheet isn't in the exam twice
                    onReplace = { other ->
                        save(picked(r), heldRoll, heldSet, replacing = other, approved = checked)
                        if (copy != null && copy.id != other.id) { recent = recent.filter { it.id != copy.id }; vm.deleteSheet(copy) }
                    },
                    // two papers with one roll, and this one is that student's: it takes the roll, and the other sheet
                    // is listed to check; its own copy saved to check goes, so it isn't in the exam twice
                    onMine = { other ->
                        save(picked(r), heldRoll, heldSet, approved = checked, from = other)
                        if (copy != null) { recent = recent.filter { it.id != copy.id }; vm.deleteSheet(copy) }
                    },
                    twin = heldTwin,
                    onLater = { keepHeld() },
                    onDiscard = { dropHeld() },
                    typeRoll = typeRoll,
                    look = heldLook,
                    picks = heldPicks,
                    onPick = { q, a -> heldPicks = heldPicks + (q to a) },
                    earlier = copy,
                )
            }
        },
    ) { AndroidView({ previewView }, Modifier.fillMaxSize()) }
}

/**
 * Everything drawn over the camera: the frame (see [ScanFrame]), what's happening, the last result, and the buttons.
 * [phase]: what the scanner is doing; [corners]: the sheet's corner squares in the camera [frame], when found;
 * [guide]: the height over width of the frame those squares make, so the guide has the sheet's shape;
 * [progress]: how near the sheet in view is to being read; [pulse]: a sheet just read, marked once.
 * [check]: a sheet held for the teacher, drawn in place of the result and the buttons.
 * [turn]: how far (0, 90, 180 or 270 degrees clockwise) to turn it all to read upright as the phone is held. The
 * camera's picture and the frame on the sheet don't turn, as in a camera app; held sideways, the buttons go
 * down the side. [onResultAction]: the result card's button.
 */
@Composable
fun ScanOverlay(
    title: String, count: String, status: String, phase: ScanPhase, corners: List<Offset>?, frame: Size,
    result: ScanResultUi?, sheetFound: Boolean, onClose: () -> Unit, onShutter: () -> Unit,
    guide: Float = SheetLayout(Layout(30, 4, "ABC", "English", 3, true, true, "", "")).frameAspect,
    check: (@Composable () -> Unit)? = null,
    turn: Int = 0,
    onResultAction: () -> Unit = {},
    progress: Float = 0f,
    pulse: ScanPulse? = null,
    camera: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        camera()
        val dot by animateColorAsState(phase.dot, tween(250), label = "dot")

        // at the guide while looking, on the sheet's corner squares once they're found; the words and buttons over
        // it, and a sheet's sign (a tick, a cross) over them all, so the panel never hides it
        ScanFrame(phase, corners, frame.width, frame.height, guide, progress, pulse, turn) {
            // clear of the system bars, and of the keyboard while the panel's roll is typed
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.ime))) {
                BoxWithConstraints(Modifier.fillMaxSize().turned(turn)) {
                    // held sideways, the title and the status above the guide, the shutter down the side (see guideOnScreen)
                    val wide = maxWidth > maxHeight
                    if (!wide) {
                        Column(Modifier.fillMaxSize()) {
                            TopBar(title, count, status, dot, onClose)
                            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
                                if (check != null) check()
                                else Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (result != null) { ResultCard(result, Modifier.fillMaxWidth(), onResultAction); Spacer(Modifier.height(20.dp)) }
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Spacer(Modifier.weight(1f))
                                        Shutter(sheetFound, onShutter)
                                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { DoneButton(onClose) }
                                    }
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxSize()) {
                            Column(Modifier.weight(1f).fillMaxHeight()) {
                                TopBar(title, count, status, dot, onClose)
                                Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.BottomStart) {
                                    if (check == null && result != null) ResultCard(result, Modifier.widthIn(max = 440.dp).fillMaxWidth(), onResultAction)
                                }
                            }
                            if (check != null) {
                                Box(Modifier.fillMaxWidth(0.56f).widthIn(max = 460.dp).fillMaxHeight().padding(12.dp), contentAlignment = Alignment.Center) { check() }
                            } else {
                                Column(Modifier.width(SideColumn).fillMaxHeight().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Spacer(Modifier.weight(1f))
                                    Shutter(sheetFound, onShutter)
                                    Box(Modifier.weight(1f), contentAlignment = Alignment.BottomCenter) { DoneButton(onClose) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Close, the exam and its count, and what the scanner is doing ([dot]: its colour). */
@Composable
private fun TopBar(title: String, count: String, status: String, dot: Color, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color(0x66000000)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Close, contentDescription = "Close", tint = Color.White)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(count, color = Color(0xCCFFFFFF), fontSize = 14.sp)
            }
        }
        Row(
            Modifier.padding(top = 12.dp).clip(RoundedCornerShape(999.dp)).background(Color(0xB3000000)).padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
            Text(status, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 10.dp))
        }
    }
}

@Composable
private fun ResultCard(result: ScanResultUi, modifier: Modifier, onAction: () -> Unit) {
    Row(modifier.clip(RoundedCornerShape(18.dp)).background(Color.White).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(result.name, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(result.detail, color = Muted, fontSize = 14.sp)
            if (result.flag != null) Text(result.flag, color = Warn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
            if (result.note != null) Text(result.note, color = Brand, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
            if (result.waiting) Text("Marked once the answer key is in", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
            if (result.action != null) TextButton(onClick = onAction, contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.heightIn(min = 44.dp)) {
                Text(result.action, color = Brand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(result.score, color = Ink, fontSize = if (result.waiting) 20.sp else 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Shutter(sheetFound: Boolean, onShutter: () -> Unit) = Box(
    Modifier.size(80.dp).clip(CircleShape).clickable(onClick = onShutter).semantics { contentDescription = "Scan now" }
        .border(4.dp, Color.White, CircleShape).padding(8.dp).clip(CircleShape)
        .background(if (sheetFound) Color.White else Color(0x59FFFFFF)),
)

@Composable
private fun DoneButton(onClose: () -> Unit) = Box(
    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x66000000)).clickable(onClick = onClose).padding(horizontal = 22.dp),
    contentAlignment = Alignment.Center,
) { Text("Done", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 16.sp) }

/**
 * Lays the content out for the screen turned [degrees] clockwise (0, 90, 180 or 270), then turns it to fit:
 * a quarter turn lays it out as wide as the screen is tall.
 */
fun Modifier.turned(degrees: Int): Modifier = if (degrees % 360 == 0) this else layout { m, c ->
    val quarter = degrees % 180 != 0
    val p = m.measure(if (quarter) Constraints(c.minHeight, c.maxHeight, c.minWidth, c.maxWidth) else c)
    val w = if (quarter) p.height else p.width; val h = if (quarter) p.width else p.height
    layout(w, h) { p.placeWithLayer((w - p.width) / 2, (h - p.height) / 2) { rotationZ = degrees.toFloat() } }
}

/**
 * The way the phone is held, 0, 90, 180 or 270 degrees, from the orientation sensor's [degrees] (0 upright,
 * 90 with its left side up, as OrientationEventListener says). It stays [current] until the phone is clearly
 * past halfway to another way, so it doesn't flick back and forth at 45°.
 */
fun heldWay(degrees: Int, current: Int): Int {
    val off = ((degrees - current) % 360 + 540) % 360 - 180   // -180..179 from the way it's held now
    return if (abs(off) <= 60) current else ((degrees + 45) % 360) / 90 * 90
}

/**
 * How far to turn what's drawn over the camera (degrees clockwise) so it reads upright the way the phone is
 * held. Held flat over a sheet, the phone can't tell which way is up, so it keeps the way it was last held.
 */
@Composable
fun rememberOverlayTurn(): Int {
    val ctx = LocalContext.current
    var held by remember { mutableIntStateOf(0) }
    DisposableEffect(ctx) {
        val listener = object : OrientationEventListener(ctx) {
            override fun onOrientationChanged(degrees: Int) {
                if (degrees != ORIENTATION_UNKNOWN) held = heldWay(degrees, held)
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose { listener.disable() }
    }
    return (360 - held) % 360
}
