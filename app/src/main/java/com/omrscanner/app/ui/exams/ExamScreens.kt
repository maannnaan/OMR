package com.omrscanner.app.ui.exams

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ExamChoices
import com.omrscanner.app.data.StudentLines
import com.omrscanner.app.data.ordinal
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.data.pythagoras.ResultSync
import com.omrscanner.app.data.pythagoras.host
import com.omrscanner.app.omr.Layout
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.labelsFor
import com.omrscanner.app.omr.layout
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Banner
import com.omrscanner.app.ui.components.ChoiceDialog
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.ChoiceCard
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.Field
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.NumberCircle
import com.omrscanner.app.ui.components.Pill
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.RowDivider
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.SectionTitle
import com.omrscanner.app.ui.components.SettingRow
import com.omrscanner.app.ui.components.SmallButton
import com.omrscanner.app.ui.components.StepRow
import com.omrscanner.app.ui.components.StepState
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.Tone
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.components.text
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.Warn

@Composable
fun rememberBundle(vm: AppViewModel, id: Long): ExamBundle? {
    val all by vm.bundles.collectAsStateWithLifecycle()
    return all.firstOrNull { it.exam.id == id }
}

/** "30 questions · 28 students · 4 sets" */
fun ExamBundle.meta(): String = buildList {
    add(plural(n, "question"))
    add(if (openRoll) "no class list" else plural(total, "student"))
    if (exam.setCode) add(plural(sets.size, "set"))
}.joinToString(" · ")

/** "18 of 28 scanned", or "18 scanned" when there's no class list to count against. */
fun ExamBundle.scannedText(): String = if (openRoll) "${sheets.size} scanned" else "${sheets.size} of $total scanned"

/**
 * How an exam stands, in a few words: what its card on Home says, put as the thing to do next. [sending]: how
 * its results stand on their way to Pythagoras, which sends them by itself.
 */
fun ExamBundle.status(sending: ResultSync.State? = null): Pair<String, Tone> = when {
    noKey && fromPythagoras -> "Get the answers from Pythagoras" to Tone.WARN
    noKey && sheets.isEmpty() -> "Add the answer key" to Tone.WARN
    noKey -> "${plural(sheets.size, "sheet")} waiting for the answer key" to Tone.WARN
    keyGaps.isNotEmpty() -> "Finish the answer key" to Tone.WARN
    reviewCount > 0 -> "${plural(reviewCount, "sheet")} to check" to Tone.WARN
    waitingCount > 0 -> "${plural(waitingCount, "sheet")} waiting for the answer key" to Tone.WARN
    sheets.isEmpty() -> "Ready to scan" to Tone.NEUTRAL
    sending is ResultSync.State.Waiting -> "${plural(sending.count, "result")} waiting for internet" to Tone.WARN
    sending is ResultSync.State.Refused -> "Results not sent: open to see why" to Tone.BAD
    fromPythagoras && toSendNow.isNotEmpty() -> "Sending ${plural(toSendNow.size, "result")}…" to Tone.NEUTRAL
    fromPythagoras && toUpload.isEmpty() && uploadedCount > 0 && exam.pyPublishAt == 0L -> "Results not published yet" to Tone.WARN
    // the card's tag says where they go
    (fromLecturer || fromPythagoras) && toUpload.isNotEmpty() -> "Send ${plural(toUpload.size, "result")}" to Tone.WARN
    else -> "${plural(sheets.size, "sheet")} scanned · average $average" to Tone.GOOD
}

// ── Home: the exams ─────────────────────────────────────────

@Composable
fun ExamsScreen(vm: AppViewModel, nav: NavController) {
    val bundles by vm.bundles.collectAsStateWithLifecycle()
    val sending by vm.sending.collectAsStateWithLifecycle()
    ExamsContent(
        bundles,
        onOpen = { nav.navigate(Routes.exam(it)) },
        onNew = { nav.navigate(Routes.NEW_EXAM) },
        onSettings = { nav.navigate(Routes.SETTINGS) },
        onDocs = { nav.navigate(Routes.DOCS) },
        sending = sending,
    )
}

/**
 * Home: the exams, newest first, each saying what to do next. With none yet, how the app works in four
 * steps. The document scanner is a separate tool, at the end.
 */
@Composable
fun ExamsContent(
    bundles: List<ExamBundle>, onOpen: (Long) -> Unit, onNew: () -> Unit, onSettings: () -> Unit, onDocs: () -> Unit = {},
    sending: Map<Long, ResultSync.State> = emptyMap(),
) {
    Screen(
        title = "My exams",
        actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Settings", tint = Ink) } },
        bottom = { PrimaryButton("New exam", onNew, icon = Icons.Outlined.Add) },
    ) {
        if (bundles.isEmpty()) item { HowItWorks() }
        items(bundles, key = { it.exam.id }) { b -> ExamCard(b, sending[b.exam.id]) { onOpen(b.exam.id) } }
        item { SectionTitle("Other tools") }
        item { ChoiceCard(Icons.Outlined.DocumentScanner, "Scan documents", "Papers and ID cards, saved as PDF", onDocs) }
    }
}

/** The whole job in four steps, for the first visit. */
@Composable
private fun HowItWorks() {
    AppCard(padding = 20.dp) {
        Text("Mark MCQ answer sheets with your phone", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Text("How it works:", fontSize = 15.sp, color = Muted, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        listOf(
            "Make an exam" to "Tap New exam below",
            "Print the OMR sheets" to "One for each student, to fill in during the exam",
            "Add the answer key" to "Tap the right answer to each question",
            "Scan the filled sheets" to "Hold the phone over each sheet: the marks come at once",
        ).forEachIndexed { i, (title, detail) ->
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                NumberCircle(i + 1, StepState.PLAIN, 34.dp)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Text(detail, fontSize = 14.sp, color = Muted)
                }
            }
        }
    }
}

@Composable
private fun ExamCard(b: ExamBundle, sending: ResultSync.State?, onClick: () -> Unit) {
    val (status, tone) = b.status(sending)
    AppCard(onClick = onClick, padding = 16.dp) {
        Text(b.exam.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(b.meta(), fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (tone == Tone.NEUTRAL) Muted else tone.text()))
            Text(status, color = if (tone == Tone.NEUTRAL) Ink else tone.text(), fontSize = 15.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f).padding(start = 8.dp))
            if (b.fromLecturer) Pill("Lecturer.bd", Tone.NEUTRAL)
            if (b.fromPythagoras) Pill("Pythagoras", Tone.NEUTRAL)
        }
        if (b.sheets.isNotEmpty() && b.total > 0 && !b.openRoll) {
            Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(InsetBg)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth((b.sheets.size.toFloat() / b.total).coerceIn(0f, 1f)).background(Brand))
            }
        }
    }
}

// ── New exam: first where it comes from, then (when made here) its sheet ──

/** The most question sets an exam made here can have: their codes are 3 digits, 101 upwards. */
private const val MAX_SETS = 899

@Composable
fun NewExamScreen(vm: AppViewModel, nav: NavController) {
    NewExamContent(
        signedIn = vm.settings.lecturerSignedIn,
        onBack = { nav.popBackStack() },
        onPythagoras = { nav.navigate(Routes.PYTHAGORAS) },
        onHere = { nav.navigate(Routes.MAKE_EXAM) },
        onLecturer = { nav.navigate(if (vm.settings.lecturerSignedIn) Routes.LECTURER_PAPERS else Routes.SIGN_IN) },
    )
}

/** One question: where does the exam come from? Each answer is one big card. */
@Composable
fun NewExamContent(signedIn: Boolean, onBack: () -> Unit, onPythagoras: () -> Unit, onHere: () -> Unit, onLecturer: () -> Unit) {
    Screen(title = "New exam", onBack = onBack) {
        item { Hint("How do you want to make it?", Modifier.padding(bottom = 4.dp), color = Ink) }
        item {
            ChoiceCard(
                Icons.Outlined.QrCodeScanner, "From Pythagoras",
                "Scan the exam's QR code from the website. Its answers and students come with it.", onPythagoras,
            )
        }
        item {
            ChoiceCard(
                Icons.Outlined.EditNote, "Make it here",
                "Choose how many questions and students, then print the sheets. You add the answers.", onHere,
            )
        }
        item {
            ChoiceCard(
                Icons.Outlined.CloudDownload, "From Lecturer.bd",
                if (signedIn) "Use one of your question papers. Its answers and students come with it." else "Sign in first, then use one of your question papers.",
                onLecturer,
            )
        }
    }
}

@Composable
fun MakeExamScreen(vm: AppViewModel, nav: NavController) {
    val bundles by vm.bundles.collectAsStateWithLifecycle()
    val classes = remember(bundles) { StudentLines.classLists(bundles) }
    MakeExamContent(
        school = vm.settings.schoolName,
        onBack = { nav.popBackStack() },
        onCreate = { title, questions, options, labels, students, sets, copyFrom ->
            vm.createExam(title, questions, options, labels, students, sets, copyFrom) { id -> nav.popBackStack(Routes.HOME, false); nav.navigate(Routes.exam(id)) }
        },
        start = vm.settings.lastExam,
        classes = classes,
    )
}

/**
 * An exam made on the phone, and with it its OMR sheet: its name; how many questions, how many choices each
 * and their letters; how many sets; its students, a new class or (from [classes]) the same as an earlier exam's.
 * It starts from [start], the last exam's choices. The sheet's picture follows every choice. [preview] draws it
 * (in the background in the app; at once in the screen-picture tests).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MakeExamContent(
    school: String, onBack: () -> Unit,
    onCreate: (title: String, questions: Int, options: Int, labels: String, students: Int, sets: Int, copyFrom: List<StudentEntity>?) -> Unit,
    preview: @Composable (Layout) -> ImageBitmap? = { rememberSheetPreview(it, 700) },
    start: ExamChoices = ExamChoices(),
    classes: List<StudentLines.ClassList> = emptyList(),
) {
    var title by rememberSaveable { mutableStateOf("") }
    var questions by rememberSaveable { mutableStateOf("${start.questions}") }
    var options by rememberSaveable { mutableIntStateOf(start.options) }
    var letters by rememberSaveable { mutableStateOf(start.letters) }
    var students by rememberSaveable { mutableStateOf("${start.students}") }
    var sets by rememberSaveable { mutableStateOf("${start.sets}") }
    // an earlier exam whose class takes this one too: its students, rolls and names; null for a new class
    var classOf by rememberSaveable { mutableStateOf<Long?>(null) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val q = questions.toIntOrNull()
    val s = students.toIntOrNull()
    val n = sets.toIntOrNull()
    val same = classes.firstOrNull { it.examId == classOf }
    // the sheet these choices make (with a stand-in number while one is being typed); a class's own rolls set its roll's digits
    val draft = ExamEntity.draft(title.trim(), (q ?: 30).coerceIn(1, 100), options, letters, (s ?: 30).coerceIn(1, 999), (n ?: 1).coerceIn(1, MAX_SETS), school)
    val layout = (if (same != null) draft.copy(rollDigits = StudentLines.copyOf(same.students).first) else draft).layout()
    val titleError = if (tried && title.isBlank()) "Give the exam a name" else null
    val qError = when {
        q == null || q !in 1..100 -> "From 1 to 100"
        !SheetLayout.fits(layout) -> "At most ${SheetLayout.maxQuestions(layout)} fit on one sheet with ${plural(options, "choice")} each"
        else -> null
    }
    val sError = if (same == null && (s == null || s !in 1..999)) "From 1 to 999" else null
    // set codes are 3 digits, 101 upwards, so there's room for 899 sets
    val setsError = if (n == null || n !in 1..MAX_SETS) "From 1 to $MAX_SETS" else null

    Screen(
        title = "Make an exam", onBack = onBack,
        bottom = {
            PrimaryButton("Create exam", {
                tried = true
                if (title.isNotBlank() && qError == null && sError == null && setsError == null) {
                    onCreate(title.trim(), q!!, options, letters, same?.students?.size ?: s!!, n!!, same?.students)
                }
            })
        },
    ) {
        item { Field(title, { title = it }, "Exam name", error = titleError, hint = "Printed on the sheets, for example Physics class test") }

        item { SectionTitle("Questions") }
        item {
            Field(questions, { questions = it }, "How many questions (MCQ)", number = true, error = if (tried || questions.isNotEmpty()) qError else null)
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(20, 25, 30, 50, 100).forEach { v -> Chip("$v", q == v, { questions = "$v" }) }
            }
        }
        item {
            FormLabel("Choices in each question")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (2..6).forEach { v -> Chip("$v", options == v, { options = v }, Modifier.weight(1f)) }
            }
        }
        item {
            FormLabel("Letters in the bubbles", "বাংলা letters print the whole sheet in Bangla.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ABC", "BANGLA", "123").forEach { l -> Chip(labelsFor(l, options).joinToString(" "), letters == l, { letters = l }) }
            }
        }
        item {
            // as many sets as the paper has (101, 102… up to 999); 1 when everyone gets the same paper
            Field(
                sets, { sets = it }, "How many question sets", number = true,
                error = if (tried || sets.isNotEmpty()) setsError else null,
                hint = when {
                    n == null || n < 1 -> "Different versions of the question paper, each with its own answers"
                    n == 1 -> "1: everyone gets the same paper, so the sheet has no set code"
                    else -> "Different versions of the question paper, each with its own answers: set codes 101 to ${100 + n}"
                },
            )
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1, 2, 3, 4, 5, 10).forEach { v -> Chip("$v", n == v, { sets = "$v" }) }
            }
        }

        item { SectionTitle("Students") }
        // a class taking another exam: its students, rolls and names, come with one tap
        if (classes.isNotEmpty()) item {
            FormLabel("A new class, or the same students as an earlier exam")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("New class", same == null, { classOf = null })
                classes.forEach { c -> Chip(c.label, classOf == c.examId, { classOf = c.examId }) }
            }
        }
        item {
            if (same == null) {
                Field(
                    students, { students = it }, "How many students", number = true,
                    error = if (tried || students.isNotEmpty()) sError else null,
                    hint = "Their rolls are 1, 2, 3… You can add their names, or your school's own rolls, later.",
                )
            } else {
                Hint("The same ${plural(same.students.size, "student")} as ${same.exam}, with their rolls and names. You can still change them after.")
            }
        }

        item { SectionTitle("Your OMR sheet") }
        item { SheetPicture(preview(layout), widthFraction = 0.7f) }
        item { Hint("You can still change it before printing.") }
    }
}

/** A heading over a row of choices, with an optional line under it. */
@Composable
private fun FormLabel(text: String, hint: String? = null) {
    Text(text, fontSize = 16.sp, color = Ink, modifier = Modifier.padding(start = 4.dp, bottom = if (hint == null) 8.dp else 0.dp))
    if (hint != null) Hint(hint, Modifier.padding(top = 2.dp, bottom = 8.dp))
}

// ── One exam: three steps, then its results ─────────────────

@Composable
fun ExamScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    var uploading by remember { mutableStateOf(false) }
    var fetching by remember { mutableStateOf(false) }
    var summary by remember { mutableStateOf<String?>(null) }
    var publishing by remember { mutableStateOf(false) }
    var askPublish by remember { mutableStateOf(false) }
    val sending by vm.sending.collectAsStateWithLifecycle()
    ExamContent(
        b, signedIn = vm.settings.lecturerSignedIn, uploading = uploading, sending = sending[id],
        publishing = publishing, onPublish = { if (!publishing) askPublish = true },
        onBack = { nav.popBackStack() },
        onSettings = { nav.navigate(Routes.examSettings(id)) },
        onKey = { nav.navigate(Routes.key(id)) },
        onPrint = { nav.navigate(Routes.print(id)) },
        onScan = { nav.navigate(Routes.scan(id)) },
        onSheet = { nav.navigate(Routes.review(id, it)) },
        onAnalysis = { nav.navigate(Routes.analysis(id)) },
        onResults = { nav.navigate(Routes.results(id)) },
        byPosition = vm.settings.resultByPosition,
        onOrder = { vm.settings.resultByPosition = it },
        onShare = { vm.shareResults(b) },
        onUpload = {
            if (!uploading) {
                uploading = true
                val done = { s: String? -> uploading = false; summary = s }
                if (b.fromPythagoras) vm.sendToPythagoras(b, done) else vm.uploadResults(b, done)
            }
        },
        onSignIn = { nav.navigate(Routes.SIGN_IN) },
        fetching = fetching,
        onGetAnswers = {
            if (b.fromPythagoras) { if (!fetching) { fetching = true; vm.getPythagorasAnswers(b) { fetching = false } } }
            else nav.navigate(Routes.key(id))
        },
    )
    summary?.let { text ->
        AlertDialog(
            onDismissRequest = { summary = null },
            title = { Text(if (b.fromPythagoras) "Pythagoras" else "Lecturer.bd") },
            text = { Text(text, fontSize = 15.sp) },
            confirmButton = { TextButton(onClick = { summary = null }) { Text("OK", color = Brand, fontWeight = FontWeight.SemiBold) } },
        )
    }
    if (askPublish) {
        val site = b.exam.pyServer?.let { host(it) } ?: "the website"
        ConfirmDialog(
            "Publish the results?",
            "Students will see their marks at $site/result with the Exam ID ${b.exam.pyExamCode}, their set code and roll. " +
                "Results sent after this show up for them too.",
            "Publish", { publishing = true; vm.publishResults(b) { publishing = false } }, { askPublish = false }, danger = false,
        )
    }
}

/**
 * One exam: its steps in the order they're done (print the sheets, add the answer key, scan, and for an exam
 * from a website, its results there), then the results. The sheets can be scanned before the answer key is
 * in: they wait, and are marked as soon as it comes ([onGetAnswers]: fetch it from Pythagoras, or open the
 * key). A Pythagoras exam's marks go to the website by themselves; [sending] says how that stands.
 */
@Composable
fun ExamContent(
    b: ExamBundle, signedIn: Boolean, uploading: Boolean,
    onBack: () -> Unit, onSettings: () -> Unit, onKey: () -> Unit, onPrint: () -> Unit, onScan: () -> Unit,
    onSheet: (Long) -> Unit, onAnalysis: () -> Unit, onShare: () -> Unit, onUpload: () -> Unit, onSignIn: () -> Unit,
    fetching: Boolean = false, onGetAnswers: () -> Unit = onKey, sending: ResultSync.State? = null,
    publishing: Boolean = false, onPublish: () -> Unit = {}, onResults: () -> Unit = {},
    byPosition: Boolean = false, onOrder: (Boolean) -> Unit = {},
) {
    var showMissing by rememberSaveable { mutableStateOf(false) }
    val toCheck = b.sheets.sortedBy { it.scannedAt }.firstOrNull { b.needsCheck(it) }

    Screen(
        title = b.exam.title, subtitle = b.meta(), onBack = onBack,
        actions = { IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, contentDescription = "Exam settings", tint = Ink) } },
        bottom = { PrimaryButton(if (b.sheets.isEmpty()) "Scan sheets" else "Scan more sheets", onScan, icon = Icons.Outlined.PhotoCamera) },
    ) {
        item {
            AppCard {
                PrintStep(b, onPrint)
                RowDivider()
                KeyStep(b, onKey)
                RowDivider()
                StepRow(
                    3, "Scan the sheets", if (b.sheets.isEmpty()) "After the exam, scan the filled sheets" else b.scannedText(),
                    if (b.sheets.isNotEmpty() && !b.openRoll && b.left == 0) StepState.DONE else StepState.PLAIN, onScan,
                )
                if (b.fromPythagoras) {
                    RowDivider()
                    PythagorasStep(b, sending, uploading, onUpload, onCheck = { toCheck?.let { onSheet(it.id) } })
                    RowDivider()
                    PublishStep(b, publishing, onPublish)
                } else if (b.fromLecturer) {
                    RowDivider()
                    SendStep(b, signedIn, uploading, onUpload, onSignIn, onCheck = { toCheck?.let { onSheet(it.id) } })
                }
            }
        }

        item { SectionTitle("Results", action = if (b.sheets.isNotEmpty()) "Share" else null, onAction = onShare) }
        if (b.sheets.isEmpty()) {
            item { Hint("Scanned sheets show up here, with each student's marks.") }
        } else {
            // first what needs the teacher, then the marks
            if (b.waitingCount > 0) item {
                val n = b.waitingCount
                Banner(
                    "${plural(n, "sheet")} ${if (n == 1) "is" else "are"} waiting for the answer key. " +
                        if (b.noKey) "They're marked as soon as it's in." else "Add the key for ${if (n == 1) "its set" else "their sets"} and they're marked at once.",
                    Tone.NEUTRAL,
                    action = when { fetching -> "Getting…"; b.fromPythagoras -> "Get answers"; else -> "Add key" },
                    onAction = { if (!fetching) onGetAnswers() },
                )
            }
            if (toCheck != null) item {
                Banner(
                    "${plural(b.reviewCount, "sheet")} need${if (b.reviewCount == 1) "s" else ""} a look before the marks are final.",
                    action = "Check", onAction = { onSheet(toCheck.id) },
                )
            }
            if (b.pointsList.isNotEmpty()) item { SummaryCard(b, onResults, onAnalysis) }
            item { ResultsCard(b, byPosition, onOrder, onSheet) }
            if (b.unmatched.isNotEmpty()) item { NotScannedCard(b, showMissing) { showMissing = !showMissing } }
        }
    }
}

/** Step 1: the OMR sheets to print. Once sheets are scanned they were evidently printed. */
@Composable
private fun PrintStep(b: ExamBundle, onPrint: () -> Unit) = StepRow(
    1, "Print the OMR sheets",
    when {
        b.fromPythagoras -> "Same sheet as on the website"
        b.openRoll -> "As many as you need"
        else -> "One for each of the ${plural(b.total, "student")}"
    },
    if (b.sheets.isNotEmpty()) StepState.DONE else StepState.PLAIN, onPrint,
)

/** Step 2: the answer key, set by set. Sheets can be scanned before it. */
@Composable
private fun KeyStep(b: ExamBundle, onKey: () -> Unit) = StepRow(
    2, "Answer key",
    when {
        b.noKey && b.fromPythagoras -> "Not here yet: get it from Pythagoras"
        b.noKey && b.sheets.isEmpty() -> "Not added yet · you can scan first"
        b.noKey -> "Not added yet · ${plural(b.sheets.size, "sheet")} waiting"
        b.keyGaps.isNotEmpty() -> if (b.exam.setCode) "${plural(b.keyGaps.size, "set")} not finished" else "${b.keyDone(b.sets.first())} of ${b.n} answered"
        b.fromPythagoras -> "From Pythagoras · " + if (b.exam.setCode) b.allSets() else "done"
        b.exam.setCode -> "Done for " + b.allSets()
        else -> "Done"
    },
    if (!b.noKey && b.keyGaps.isEmpty()) StepState.DONE else StepState.TODO, onKey,
)

/** "both sets", "all 4 sets". */
private fun ExamBundle.allSets() = if (sets.size == 2) "both sets" else "all ${plural(sets.size, "set")}"

/**
 * Step 4 on a Pythagoras exam: its results on the website, for the students' result page. Each marked sheet
 * goes up by itself, so this says how that stands, with a button only when the teacher has something to do:
 * try again after the website refused them (or there's no internet), or send the ones whose answer key isn't
 * finished, which don't go by themselves.
 */
@Composable
private fun PythagorasStep(b: ExamBundle, sending: ResultSync.State?, busy: Boolean, onSend: () -> Unit, onCheck: () -> Unit) {
    val title = "Results on Pythagoras"
    val sent = b.uploadedCount
    val auto = b.toSendNow.size
    val byHand = b.toUpload.size - auto
    val site = b.exam.pyServer?.let { host(it) } ?: "the website"
    val tryAgain: @Composable () -> Unit = { SmallButton(if (busy) "Sending…" else "Try again", onSend, enabled = !busy) }
    when {
        b.sheets.isEmpty() -> StepRow(4, title, "Each sheet goes up by itself once it's marked", StepState.PLAIN, null)
        sending is ResultSync.State.Refused -> StepRow(4, title, sending.message, StepState.TODO, if (busy) null else onSend, tryAgain)
        sending is ResultSync.State.Waiting -> StepRow(
            4, title, if (sending.count > 0) "${plural(sending.count, "result")} wait for internet, then go by themselves" else "Changes wait for internet, then go by themselves",
            StepState.TODO, if (busy) null else onSend, tryAgain,
        )
        sending is ResultSync.State.Sending || auto > 0 -> StepRow(4, title, "Sending ${plural(sending?.count ?: auto, "result")}…", StepState.PLAIN, null)
        byHand > 0 -> StepRow(
            4, title, "${plural(byHand, "result")} wait${if (byHand == 1) "s" else ""} for the answer key to be finished",
            StepState.TODO, if (busy) null else onSend,
        ) { SmallButton(if (busy) "Sending…" else "Send now", onSend, enabled = !busy) }
        b.reviewCount > 0 -> StepRow(
            4, title, if (sent == 0) "First check the ${plural(b.reviewCount, "sheet")} that need${if (b.reviewCount == 1) "s" else ""} a look" else "$sent sent · check the other ${b.reviewCount} first",
            StepState.TODO, onCheck,
        )
        b.waitingCount > 0 -> StepRow(
            4, title, if (sent == 0) "They go up once the answer key is in" else "$sent sent · the rest go once the answer key is in", StepState.PLAIN, null,
        )
        else -> StepRow(4, title, "All ${plural(sent, "result")} sent to $site", StepState.DONE, null)
    }
}

/**
 * Step 5 on a Pythagoras exam: letting the students see their results on the website. Publishing from here
 * releases them now; a time can also be set on the website. Results sent after it show up for them too.
 */
@Composable
private fun PublishStep(b: ExamBundle, publishing: Boolean, onPublish: () -> Unit) {
    val title = "Publish for students"
    val site = b.exam.pyServer?.let { host(it) } ?: "the website"
    val at = b.exam.pyPublishAt
    val button: @Composable (String) -> Unit = { label -> SmallButton(if (publishing) "Publishing…" else label, onPublish, enabled = !publishing) }
    when {
        b.published() == true -> StepRow(5, title, "Published: students see theirs at $site/result", StepState.DONE, null)
        b.uploadedCount == 0 -> StepRow(5, title, "Once the results are on the website", StepState.PLAIN, null)
        at != null && at > 0 -> StepRow(5, title, "Students see them from ${publishTime(at)}", StepState.PLAIN, if (publishing) null else onPublish) { button("Publish now") }
        at == 0L -> StepRow(5, title, "Students can't see them yet", StepState.TODO, if (publishing) null else onPublish) { button("Publish") }
        else -> StepRow(5, title, "Let students see theirs at $site/result", StepState.PLAIN, if (publishing) null else onPublish) { button("Publish") }
    }
}

/** "5 Dec, 4:00 PM" */
private fun publishTime(at: Long): String = java.text.SimpleDateFormat("d MMM, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(at))

/**
 * Step 4 on an exam from Lecturer.bd: sending the marks back to it. Its button sends the checked ones it
 * doesn't have yet; sheets that need a look, or wait for the key, go once they're ready.
 */
@Composable
private fun SendStep(b: ExamBundle, signedIn: Boolean, sending: Boolean, onSend: () -> Unit, onSignIn: () -> Unit, onCheck: () -> Unit) {
    val ready = b.toUpload.size
    val site = if (b.fromLecturer) "Lecturer.bd" else "Pythagoras"
    val sent = b.uploadedCount
    val title = "Send to $site"
    when {
        b.sheets.isEmpty() -> StepRow(4, title, "The marks, once the sheets are scanned", StepState.PLAIN, null)
        b.fromLecturer && !signedIn -> StepRow(4, title, "Sign in to Lecturer.bd first", StepState.TODO, onSignIn)
        ready > 0 -> StepRow(
            4, title, if (sent == 0) "${plural(ready, "result")} ready" else "$sent of ${b.sheets.size} sent",
            StepState.TODO, if (sending) null else onSend,
        ) { SmallButton(if (sending) "Sending…" else "Send $ready", onSend, enabled = !sending) }
        b.reviewCount > 0 -> StepRow(
            4, title, if (sent == 0) "First check the ${plural(b.reviewCount, "sheet")} that need${if (b.reviewCount == 1) "s" else ""} a look" else "$sent sent · check the other ${b.reviewCount} first",
            StepState.TODO, onCheck,
        )
        b.waitingCount > 0 -> StepRow(
            4, title, if (sent == 0) "The marks, once the answer key is in" else "$sent sent · the rest wait for the answer key", StepState.PLAIN, null,
        )
        else -> StepRow(4, title, "All ${plural(sent, "result")} sent", StepState.DONE, null)
    }
}

@Composable
private fun SummaryCard(b: ExamBundle, onResults: () -> Unit, onAnalysis: () -> Unit) {
    val marks = b.pointsList
    AppCard {
        Row(Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            Stat(b.average, "Average", Modifier.weight(1f))
            Stat(b.scoreText(marks.maxOrNull()).takeIf { marks.isNotEmpty() } ?: "—", "Highest", Modifier.weight(1f))
            Stat(b.scoreText(marks.minOrNull()).takeIf { marks.isNotEmpty() } ?: "—", "Lowest", Modifier.weight(1f))
        }
        RowDivider(0.dp)
        SettingRow("Result sheet", "Everyone's marks and positions, as a PDF", onResults)
        RowDivider()
        SettingRow("Question analysis", "Which questions were hardest", onAnalysis)
    }
}

@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
        Text(label, fontSize = 13.sp, color = Muted)
    }
}

/**
 * Every scanned sheet, the ones that need a look first; then [byPosition], highest marks first with each one's
 * place (equal marks share one, as on the result sheet), else by roll. Each row has a slim bar of its marks.
 */
@Composable
private fun ResultsCard(b: ExamBundle, byPosition: Boolean, onOrder: (Boolean) -> Unit, onSheet: (Long) -> Unit) {
    // places mean something once two sheets are marked
    val ranks = b.positions.size > 1
    val ranked = byPosition && ranks
    val rows = remember(b, ranked) {
        // rolls in number order; one not read in full ("02?") after them
        val byRoll = compareBy<SheetEntity>({ it.roll.toIntOrNull() ?: Int.MAX_VALUE }, { it.roll })
        val order = compareByDescending<SheetEntity> { b.needsCheck(it) }
        b.sheets.sortedWith(if (ranked) order.thenBy { b.positions[it.id] ?: Int.MAX_VALUE }.then(byRoll) else order.then(byRoll))
    }
    Column {
        if (ranks) Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("By roll", !byPosition, { onOrder(false) }, Modifier.weight(1f))
            Chip("By position", byPosition, { onOrder(true) }, Modifier.weight(1f))
        }
        AppCard {
            rows.forEachIndexed { i, s ->
                if (i > 0) RowDivider()
                // a sheet to check has no place yet: its marks may change
                ResultRow(b, s, place = if (ranked && !b.needsCheck(s)) b.positions[s.id] else null) { onSheet(s.id) }
            }
        }
    }
}

/** One sheet in the results: whose it is, anything to check, and its marks with a bar; [place]: its position, when shown. */
@Composable
private fun ResultRow(b: ExamBundle, s: SheetEntity, place: Int?, onClick: () -> Unit) {
    val known = b.student(s.roll) != null
    val name = b.nameOf(s)
    // without a class list the name is the roll already, so the line under it needn't say it again
    val detail = listOfNotNull("Roll ${s.roll.ifBlank { "—" }}".takeIf { it != name }, "Set ${s.setCode}".takeIf { b.exam.setCode }).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (place != null) Text(ordinal(place), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (place <= 3) Brand else Muted, modifier = Modifier.width(46.dp))
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = if (known) Ink else Warn, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, fontSize = 14.sp, color = Muted)
        }
        if (b.needsCheck(s)) Pill(b.flagText(s), Tone.WARN, Modifier.padding(horizontal = 8.dp))
        if (b.waiting(s)) Pill("No key yet", Tone.NEUTRAL, Modifier.padding(start = 8.dp))
        else Column(horizontalAlignment = Alignment.End) {
            Text(b.scoreText(s), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            b.points(s)?.let { ScoreBar(b.percentOf(it)) }
        }
    }
}

/** A slim bar of a sheet's marks, [percent] of full marks. */
@Composable
private fun ScoreBar(percent: Double) {
    Box(Modifier.padding(top = 6.dp).width(56.dp).height(5.dp).clip(RoundedCornerShape(3.dp)).background(InsetBg)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth((percent / 100).toFloat().coerceIn(0f, 1f)).background(markColor(percent)))
    }
}

/** The colour of a mark, as Question analysis has them: red under 40% of full marks, amber under 60%, green from there. */
fun markColor(percent: Double): Color = when {
    percent < 40 -> Bad
    percent < 60 -> Warn
    else -> Brand
}

@Composable
private fun NotScannedCard(b: ExamBundle, open: Boolean, onToggle: () -> Unit) {
    AppCard {
        Row(Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 60.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Not scanned yet", fontSize = 16.sp, color = Ink, modifier = Modifier.weight(1f))
            Text("${b.unmatched.size}", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Muted)
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = if (open) "Hide" else "Show", tint = Muted, modifier = Modifier.padding(start = 8.dp))
        }
        if (open) b.unmatched.forEach { st ->
            RowDivider()
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(st.name.ifBlank { "Roll ${st.roll}" }, fontSize = 15.sp, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Roll ${st.roll}", fontSize = 14.sp, color = Muted)
            }
        }
    }
}

// ── Exam settings: name, class, students, marking, delete ───

@Composable
fun ExamSettingsScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    ExamSettingsContent(
        b,
        onBack = { nav.popBackStack() },
        onSave = { vm.updateExam(it) },
        onStudents = { nav.navigate(Routes.students(id)) },
        onDelete = { vm.deleteExam(id); nav.popBackStack(Routes.HOME, false) },
    )
}

@Composable
fun ExamSettingsContent(b: ExamBundle, onBack: () -> Unit, onSave: (ExamEntity) -> Unit, onStudents: () -> Unit, onDelete: () -> Unit) {
    var dialog by remember { mutableStateOf<String?>(null) }
    Screen(title = "Exam settings", subtitle = b.exam.title, onBack = onBack) {
        item {
            AppCard {
                SettingRow("Exam name", b.exam.title, { dialog = "name" })
                RowDivider()
                SettingRow("Class", b.exam.className.ifBlank { "Not set" }, { dialog = "class" })
                RowDivider()
                SettingRow(
                    "Students",
                    when {
                        b.openRoll -> "No class list on Pythagoras · rolls are shown by number"
                        b.fromPythagoras -> plural(b.total, "student") + " · from Pythagoras"
                        b.fromLecturer -> plural(b.total, "student") + " · from Lecturer.bd"
                        else -> plural(b.total, "student") + " · add or change names"
                    },
                    onStudents,
                )
            }
        }
        item { SectionTitle("Marking") }
        item {
            AppCard {
                SettingRow(
                    "Two answers on one question",
                    if (b.exam.doubleRule == "wrong") "Counted wrong, as in board exams" else "I choose on each sheet",
                    { dialog = "double" },
                )
            }
        }
        item { Hint("A much lighter second mark counts as rubbed out, so the darker one is marked. A question left blank gets 0.") }
        item {
            Spacer(Modifier.height(12.dp))
            SecondaryButton("Delete exam", { dialog = "delete" }, Modifier.fillMaxWidth(), icon = Icons.Outlined.Delete, color = Bad)
        }
    }
    when (dialog) {
        "name" -> TextDialog("Exam name", b.exam.title, { onSave(b.exam.copy(title = it)) }, { dialog = null }, note = "It's printed on the OMR sheets.", check = { if (it.isBlank()) "Give the exam a name" else null })
        "class" -> TextDialog("Class", b.exam.className, { onSave(b.exam.copy(className = it)) }, { dialog = null }, label = "For example: Class 10, Section B")
        "double" -> ChoiceDialog(
            "Two answers on one question",
            listOf("wrong" to "Count it wrong (board rule)", "review" to "Let me choose on each sheet"),
            b.exam.doubleRule, { onSave(b.exam.copy(doubleRule = it)) }, { dialog = null },
        )
        "delete" -> ConfirmDialog(
            "Delete this exam?",
            "Its answer keys, students and ${plural(b.sheets.size, "scanned sheet")} will be removed from this phone. This can't be undone.",
            "Delete", onDelete, { dialog = null },
        )
    }
}

// ── Students ────────────────────────────────────────────────

@Composable
fun StudentsScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    if (b.fromLecturer || b.fromPythagoras) {
        Screen(title = "Students", subtitle = plural(b.students.size, "student"), onBack = { nav.popBackStack() }) {
            item {
                Hint(
                    when {
                        b.fromLecturer -> "These came with the paper from Lecturer.bd, with the rolls their sheets are read by."
                        b.students.isEmpty() -> "The exam on Pythagoras has no class list, so every roll read in full is taken and shown by its number. Add the class to the exam on the website, then bring the exam in again for names."
                        else -> "These came with the exam from Pythagoras, with the rolls their sheets are read by."
                    },
                )
            }
            if (b.students.isNotEmpty()) item {
                AppCard {
                    b.students.forEachIndexed { i, st ->
                        if (i > 0) RowDivider()
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(st.name.ifBlank { "Roll ${st.roll}" }, fontSize = 15.sp, color = Ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Roll ${st.roll}", fontSize = 14.sp, color = Muted)
                        }
                    }
                }
            }
        }
        return
    }
    val all by vm.bundles.collectAsStateWithLifecycle()
    val classes = remember(all, b.exam.id) { StudentLines.classLists(all, except = b.exam.id) }
    StudentsContent(
        b, classes, onBack = { nav.popBackStack() },
        onSave = { vm.setStudents(b, it); nav.popBackStack() },
        onProblem = vm::toast,
        onRollDigits = { vm.updateExam(b.exam.copy(rollDigits = it)) },
    )
}

/** The longest roll a sheet has room for. */
private const val MOST_ROLL_DIGITS = 8

/**
 * The class list of an exam made here, as text: one student per line, the roll first when the school has its
 * own. The line under it says what it understood, or what's wrong. [start]: the text to begin with, else the list.
 */
@Composable
fun StudentsContent(
    b: ExamBundle, classes: List<StudentLines.ClassList>, onBack: () -> Unit,
    onSave: (List<Pair<String, String>>) -> Unit, onProblem: (String) -> Unit, onRollDigits: (Int) -> Unit,
    start: String? = null,
) {
    var text by rememberSaveable(b.exam.id) { mutableStateOf(start ?: StudentLines.format(b.students)) }
    var copying by remember { mutableStateOf(false) }
    val digits = b.exam.rollDigits
    val parsed = remember(text, digits) { StudentLines.parse(text, digits) }
    val locked = b.sheets.isNotEmpty()
    // a roll longer than the sheet's, which the sheet could take instead while nothing is scanned
    val wider = (parsed.problem as? StudentLines.Problem.TooLong)?.roll?.length
        ?.takeIf { n -> digits > 0 && !locked && n <= MOST_ROLL_DIGITS && SheetLayout.fits(b.exam.copy(rollDigits = n).layout()) }
    val problem = parsed.problem?.text(b.exam, locked)
    Screen(
        title = "Students", subtitle = plural(parsed.students.size, "student"), onBack = onBack,
        bottom = {
            PrimaryButton("Save", {
                when {
                    parsed.students.isEmpty() -> onProblem("Add at least one student")
                    problem != null -> onProblem(problem)
                    else -> onSave(parsed.students)
                }
            })
        },
    ) {
        item {
            Hint(
                "One student per line. Start the line with the student's roll if your school has its own, as in " +
                    "“105 Rahim Uddin”; a line with just a name takes the next roll. A list pasted from Excel works too.",
            )
        }
        item { Field(text, { text = it }, "Class list", singleLine = false, minHeight = 320.dp, error = problem, hint = parsed.summary()) }
        if (wider != null) item {
            Banner("The sheet's roll can have ${plural(wider, "digit")} instead. Sheets printed before that need printing again.", Tone.WARN, "Change") { onRollDigits(wider) }
        }
        if (classes.isNotEmpty()) item { SecondaryButton("Copy from another exam", { copying = true }, Modifier.fillMaxWidth(), icon = Icons.Outlined.ContentCopy) }
        if (locked) item { Banner("Sheets already scanned keep the roll they were read with.", Tone.WARN) }
    }
    if (copying) {
        ChoiceDialog(
            "Copy a class list", classes.map { it.examId to it.detail }, null,
            { id -> classes.firstOrNull { it.examId == id }?.let { text = StudentLines.format(it.students) } },
            { copying = false },
            note = "Its rolls and names take the place of the list here. Nothing changes until you save.",
        )
    }
}

/** What a class list holds, for the line under it: "28 students · rolls 101 to 128". */
internal fun StudentLines.Parsed.summary(): String {
    val rolls = students.map { it.first }.sortedWith(compareBy({ it.length }, { it }))
    return when (rolls.size) {
        0 -> "No students yet"
        1 -> "1 student · roll ${rolls[0]}"
        else -> "${plural(rolls.size, "student")} · rolls ${rolls.first()} to ${rolls.last()}"
    }
}

/** What's wrong with a class list for [exam]'s sheet, in a sentence; [locked]: sheets are scanned, so its roll can't change. */
internal fun StudentLines.Problem.text(exam: ExamEntity, locked: Boolean): String = when (this) {
    is StudentLines.Problem.Twice -> "Roll $roll is on two lines."
    is StudentLines.Problem.TooLong -> {
        val has = "Roll $roll has ${plural(roll.length, "digit")}"
        when {
            digits == 0 -> "Roll $roll is too long for a roll."
            roll.length > MOST_ROLL_DIGITS -> "$has; a roll on the sheet has $MOST_ROLL_DIGITS at most."
            locked -> "$has, but the sheet's roll has $digits, and that can't change now that sheets are scanned."
            !SheetLayout.fits(exam.copy(rollDigits = roll.length).layout()) ->
                "$has, but the sheet's roll has $digits, and a longer roll doesn't fit on one sheet with ${plural(exam.questions, "question")}."
            else -> "$has, but the sheet's roll has $digits."
        }
    }
}
