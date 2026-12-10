package com.omrscanner.app.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.MarksDiff
import com.omrscanner.app.data.SAME_SHEET
import com.omrscanner.app.data.db.SheetEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.OmrReader
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.fieldColors
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.Warn
import com.omrscanner.app.ui.theme.WarnSoft

/** What the scanner read from a sheet held back from saving. */
data class SheetRead(val roll: String, val rollAlt: String, val set: String, val setAlt: String, val marks: List<Mark>) {
    companion object {
        fun of(r: OmrReader.Result) = SheetRead(r.roll, r.rollAlt, r.set, r.setAlt, r.marks)
    }
}

/**
 * The codes [read] could be where its columns have more than one bubble filled ([alt]: "column:digits" for each,
 * comma-separated, as the reader gives it; a sheet saved by app 1.8.3 or before has one): every way of taking one
 * digit in each. Only ones read in full; none if [alt] doesn't fit [read], or they're too many to be any help.
 */
fun bubbleChoices(read: String, alt: String): List<String> {
    if (alt.isEmpty()) return emptyList()
    var codes = listOf(read)
    for (entry in alt.split(',')) {
        val col = entry.substringBefore(':', "").toIntOrNull() ?: return emptyList()
        if (col !in read.indices || read[col] != '?') return emptyList()
        codes = codes.flatMap { c -> entry.substringAfter(':').map { d -> c.substring(0, col) + d + c.substring(col + 1) } }
        if (codes.size > 100) return emptyList()
    }
    return codes.filter { c -> c.all(Char::isDigit) }
}

/** What [alt] says was filled: "Two bubbles are" (one column, two bubbles), else "More than one bubble is". */
fun filledWords(alt: String): String =
    if (!alt.contains(',') && alt.substringAfter(':').length == 2) "Two bubbles are" else "More than one bubble is"

/** "021 or 023", "021, 023 or 028". */
fun orList(v: List<String>): String = if (v.size <= 2) v.joinToString(" or ") else v.dropLast(1).joinToString(", ") + " or " + v.last()

/** "Q12 and Q18", "Q5, Q12 and Q18". */
fun andList(v: List<String>): String = if (v.size <= 2) v.joinToString(" and ") else v.dropLast(1).joinToString(", ") + " and " + v.last()

/** Questions by number: "Q12", "Q12 and Q18". */
fun qNames(qs: List<Int>): String = andList(qs.map { "Q${it + 1}" })

/** A question with two answers left as it is: neither counts (no marks for it), and the sheet is checked. */
const val NEITHER = Mark.DOUBLE

/** [marks] with the teacher's [picks] put in: question → the answer that counts, or [NEITHER]. */
fun withPicks(marks: List<Mark>, picks: Map<Int, Int>): List<Mark> =
    marks.mapIndexed { q, m -> picks[q]?.takeIf { it >= 0 }?.let { Mark(it, fixed = true) } ?: m }

/**
 * Whether a sheet just read is saved as it is: its roll read in full (one bubble in each column) and no other
 * sheet's, its set one of the exam's, and no two answers to choose between. Otherwise it's held for the teacher,
 * the panel open. [earlier]: this same sheet, saved before to check, whose place it would take.
 */
fun savesAsRead(b: ExamBundle, read: SheetRead, earlier: Long? = null): Boolean =
    b.rollOk(read.roll) && b.setOk(read.set) && b.rollTaken(read.roll, except = earlier) == null && b.toChoose(read.marks).isEmpty()

/** Whether a saved sheet's roll and set are right as they stand: a roll read in full that no other sheet has, and one of the exam's sets. */
fun rollAndSetRight(b: ExamBundle, s: SheetEntity): Boolean =
    b.rollOk(s.roll) && b.setOk(s.setCode) && b.rollTaken(s.roll, except = s.id) == null

/** The same student's sheet scanned again, settled by the scanner without asking (see [rescanOf]): the fuller reading wins. */
sealed interface Rescan {
    /** The earlier scan. */
    val sheet: SheetEntity
    /** The questions read on one scan and blank on the other. */
    val questions: List<Int>

    /** Answers read now that the earlier scan missed, and nothing else different: this reading takes its place. */
    data class Replace(override val sheet: SheetEntity, override val questions: List<Int>) : Rescan

    /** Answers the earlier scan has that this reading missed, or none different: the earlier scan stays, and this isn't saved. */
    data class Keep(override val sheet: SheetEntity, override val questions: List<Int>) : Rescan

    /** What the scanner's card says of it: "Scanned again: Q12 read this time", "Q12 wasn't seen this time; the earlier scan has it". */
    fun note(): String? = when {
        this is Replace -> "Scanned again: ${qNames(questions)} read this time"
        questions.isEmpty() -> null
        questions.size == 1 -> "${qNames(questions)} wasn't seen this time; the earlier scan has it"
        else -> "${qNames(questions)} weren't seen this time; the earlier scan has them"
    }
}

/**
 * [read] as the same student's sheet scanned again, when the scanner settles it by itself ([Rescan]): its roll
 * read in full and saved before on a sheet whose roll and set are right, under the same set, and its answers
 * different only by up to [SAME_SHEET] read on one scan and blank on the other. Null for a new sheet or one to
 * ask about. Never on an exam without a roll: two good students' sheets can look like one sheet with a mark
 * added (one answered all 30, the other left Q30 blank), with no roll to tell them apart (see [twinOf]).
 */
fun rescanOf(b: ExamBundle, read: SheetRead): Rescan? {
    if (b.exam.rollDigits == 0 || !b.rollOk(read.roll) || !b.setOk(read.set)) return null
    val earlier = b.rollTaken(read.roll) ?: return null
    if (!rollAndSetRight(b, earlier) || (b.exam.setCode && earlier.setCode != read.set)) return null
    val was = b.marks(earlier)
    val d = b.diff(read.marks, was)
    if (d.faint.isNotEmpty() || d.changed.isNotEmpty()) return null
    return when {
        d.gained.isEmpty() && d.lost.size <= SAME_SHEET -> Rescan.Keep(earlier, d.lost)
        d.lost.isEmpty() && d.gained.size <= SAME_SHEET && b.toChoose(keepFixed(read.marks, was)).isEmpty() -> Rescan.Replace(earlier, d.gained)
        else -> null
    }
}

/** [marks] read now, with the answers the teacher fixed on [was], the earlier scan of the same sheet, kept as they set them. */
fun keepFixed(marks: List<Mark>, was: List<Mark>): List<Mark> = marks.mapIndexed { i, m -> was.getOrNull(i)?.takeIf { it.fixed } ?: m }

/**
 * On an exam without a roll, the saved sheet [read] most likely is, scanned again: the same set and nearly the
 * same answers ([com.omrscanner.app.data.MarksDiff.samePaper]). It's asked about rather than saved twice. One
 * with exactly the same answers is known before this ([ExamBundle.alreadyScanned]).
 */
fun twinOf(b: ExamBundle, read: SheetRead): SheetEntity? =
    if (b.exam.rollDigits > 0) null
    else b.sheets.asSequence()
        .filter { !b.exam.setCode || it.setCode == read.set }
        .map { it to b.diff(read.marks, b.marks(it)) }
        .filter { (_, d) -> d.count > 0 && d.samePaper }
        .minByOrNull { (_, d) -> d.count }?.first

/**
 * How a sheet held back from saving shows over the camera: violet ([ScanPhase.AGAIN]) when its roll's earlier
 * scan is this same paper (see [com.omrscanner.app.data.MarksDiff.samePaper]), red ([ScanPhase.FIX]) when
 * something on it is to be put right: its roll or set, a question with two answers to choose between, or another
 * student's roll. A set to put right is red even on the same sheet scanned again: it's put right before it
 * replaces that scan. [except]: this same sheet's copy saved before to check, which isn't another scan of it.
 */
fun heldLookOf(b: ExamBundle, read: SheetRead, except: Long? = null): ScanPhase {
    if (!b.setOk(read.set)) return ScanPhase.FIX
    val earlier = if (b.rollOk(read.roll)) b.rollTaken(read.roll, except) else null
    return if (earlier != null && b.diff(read.marks, b.marks(earlier)).samePaper) ScanPhase.AGAIN else ScanPhase.FIX
}

/**
 * What [d], how a sheet held reads against [was], an earlier scan with [read] differing, says about the two:
 * the same paper, or two. [labels]: the answers' letters. [roll]: the earlier scan has this sheet's roll.
 */
fun sameSheetText(d: MarksDiff, read: List<Mark>, was: List<Mark>, labels: List<String>, roll: Boolean): String {
    fun said(m: Mark) = when {
        m.v >= 0 -> labels.getOrElse(m.v) { "${m.v + 1}" }
        m.v == Mark.DOUBLE -> "both " + andList(m.multi.map { labels.getOrElse(it) { "${it + 1}" } })
        else -> "blank"
    }
    val two = if (roll) "two students have this roll filled in. Check the name written on this one." else "another student's sheet."
    return when {
        d.count == 0 -> "The same answers: it's the same sheet, scanned again."
        d.changed.isNotEmpty() -> {
            val q = d.changed.first()
            val rest = d.count - 1
            "Q${q + 1} is ${said(read[q])} here and ${said(was[q])} on that scan" +
                (if (rest == 1) ", and one more answer differs" else if (rest > 1) ", and $rest more differ" else "") + ": $two"
        }
        d.samePaper -> "${qNames(d.all)} read differently: most likely the same sheet."
        else -> "${plural(d.count, "answer")} read differently: most likely $two"
    }
}

/**
 * A sheet held back from saving, shown while the teacher still has it in hand. Its roll and set can be put
 * right, with what's wrong said as they're typed or picked, and on an exam whose teacher chooses on each sheet,
 * the answer that counts for each question with two filled. No two sheets share a roll: when another sheet has
 * this one's, the panel says how their answers differ and offers to replace that scan (the same paper scanned
 * again) or, for two papers, to change this one's roll or to give it the roll and the other sheet to check, the
 * likelier first; it can't be saved beside the other.
 * [roll], [set] and [picks]: as the teacher has them now. [look]: its colour, as the screen has it (see [heldLookOf]).
 * [typeRoll]: the roll box opens with the keyboard. [earlier]: this same sheet, saved before to check with its roll
 * or set still wrong: saving puts this reading in its place, so it's no other sheet whose roll this one has.
 * [onMine]: this paper is the roll's, and the sheet saved with it before is another student's (see
 * [com.omrscanner.app.data.ExamRepository.takeRoll]). [twin]: on an exam without a roll, the sheet saved before
 * that this most likely is (see [twinOf]).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SheetCheckPanel(
    b: ExamBundle, read: SheetRead, roll: String, set: String,
    onRoll: (String) -> Unit, onSet: (String) -> Unit,
    onSave: () -> Unit, onReplace: (SheetEntity) -> Unit, onLater: () -> Unit, onDiscard: () -> Unit,
    typeRoll: Boolean = false,
    look: ScanPhase = ScanPhase.FIX,
    picks: Map<Int, Int> = emptyMap(),
    onPick: (question: Int, answer: Int) -> Unit = { _, _ -> },
    earlier: SheetEntity? = null,
    onMine: (SheetEntity) -> Unit = {},
    twin: SheetEntity? = null,
) {
    // what the panel asks for is settled by what was read, so a field doesn't vanish while it's being typed in
    val askRoll = b.exam.rollDigits > 0 && (!b.rollOk(read.roll) || b.sheetWithRoll(read.roll, except = earlier?.id) != null)
    val askSet = !b.setOk(read.set)
    val choose = b.toChoose(read.marks)
    val chosen = choose.all { it in picks }
    val student = b.student(roll)
    val rollOk = b.rollOk(roll)
    val setOk = b.setOk(set)
    val taken = if (rollOk) b.sheetWithRoll(roll, except = earlier?.id) else null
    // the sheet saved before that this one could be: the one with its roll, or without a roll, nearly its answers
    val other = taken ?: twin
    // saved to check later only under a roll no other sheet has, and never beside the sheet it's most likely
    val canLater = b.rollTaken(b.rollToKeep(roll, read.roll), except = earlier?.id) == null && twin == null
    val points = if (setOk) b.points(withPicks(read.marks, picks), b.key(set)) else null
    fun nameOf(st: StudentEntity) = st.name.ifBlank { "Roll ${st.roll}" }
    val focus = remember { FocusRequester() }
    fun typeAnother() { onRoll(""); runCatching { focus.requestFocus() } }
    LaunchedEffect(Unit) { if (typeRoll && askRoll) runCatching { focus.requestFocus() } }

    // a band of the screen's colour along the top, over what scrolls: red, something to put right; violet, scanned already
    val band = Brush.horizontalGradient(listOf(look.from, look.to))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White)
            .drawWithContent { drawContent(); drawRect(band, size = Size(size.width, 6.dp.toPx())) }
            .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Check this sheet", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                val known = listOfNotNull(
                    student?.let { "Roll $roll · ${nameOf(it)}" }.takeIf { !askRoll && b.exam.rollDigits > 0 },
                    "Set $set".takeIf { !askSet && b.exam.setCode },
                    if (earlier != null) "Saved earlier to check" else "Not saved yet",
                )
                Text(known.joinToString(" · "), color = Muted, fontSize = 14.sp)
            }
            if (points != null) Text(b.scoreText(points), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
        }

        if (askRoll) {
            val digits = b.students.firstOrNull()?.roll?.length ?: b.exam.rollDigits
            val two = bubbleChoices(read.roll, read.rollAlt)
            OutlinedTextField(
                value = roll, onValueChange = { onRoll(it.filter(Char::isDigit).take(digits)) }, label = { Text("Roll") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 14.dp).fillMaxWidth().focusRequester(focus),
            )
            val (note, tone) = when {
                roll.isEmpty() && two.size in 2..4 -> "${filledWords(read.rollAlt)} filled: it could be ${orList(two)}" to Warn
                roll.isEmpty() && read.rollAlt.isNotEmpty() ->
                    "${filledWords(read.rollAlt)} filled in the roll (read as ${read.roll}). Check the roll written above the bubbles" to Warn
                roll.isEmpty() && read.roll.contains('?') -> "Read as ${read.roll}: a digit couldn't be read" to Warn
                roll.length < digits -> "Enter $digits digits" to Muted
                student == null -> "Roll $roll isn't on the student list" to Bad
                taken != null -> nameOf(student) to Warn   // the box below says the rest
                else -> "✓ ${nameOf(student)}" to Brand
            }
            Text(note, color = tone, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
            // the rolls the filled bubbles make (of many, those on the class list), then the students not scanned yet,
            // the ones most like what was read first
            fun alike(r: String) = r.indices.count { i -> read.roll.getOrNull(i) == r[i] }
            val made = if (two.size <= 4) two else two.filter { r -> b.students.any { it.roll == r } }
            val choices = (made.mapNotNull { b.student(it) } + b.unmatched.sortedWith(compareByDescending<StudentEntity> { alike(it.roll) }.thenBy { it.roll }))
                .distinctBy { it.roll }.take(12)
            if (choices.isNotEmpty()) {
                LazyRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(choices) { st ->
                        // a student on the class list with their name; any other roll by its number alone
                        val listed = b.students.any { it.roll == st.roll }
                        Chip(if (listed && st.name.isNotBlank()) "${st.roll} · ${st.name.trim().substringBefore(' ')}" else st.roll, roll == st.roll, { onRoll(st.roll) })
                    }
                }
            }
        }

        if (askSet) {
            val digits = read.set.length.takeIf { it > 0 } ?: 3
            Text("Set code", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
            if (!b.noKey) {
                fun pointsFor(code: String) = b.points(read.marks, b.key(code))
                // the sets it could be (two filled bubbles give two; a blank digit, any), the one giving the most marks first
                val pattern = Regex("^" + read.set.replace("?", "\\d") + "$")
                val likely = bubbleChoices(read.set, read.setAlt).filter { b.key(it) != null }.ifEmpty { b.sets.filter { pattern.matches(it) } }
                val shown = (likely.sortedByDescending { pointsFor(it) ?: 0.0 } + b.sets).distinct().take(6)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { code -> Chip("$code · ${b.scoreText(pointsFor(code))}", set == code, { onSet(code) }) }
                }
                if (b.sets.size > shown.size) SetField(set, digits, "Or type the set code", onSet)
            } else {
                SetField(set, digits, "Set code", onSet)
            }
            val codes = bubbleChoices(read.set, read.setAlt)
            val note = when {
                setOk -> null
                set.isEmpty() && read.set.contains('?') && read.setAlt.isNotEmpty() -> (
                    if (codes.size in 2..4) "${filledWords(read.setAlt)} filled in the set code: it could be ${orList(codes)}. Check the question paper."
                    else "${filledWords(read.setAlt)} filled in the set code (${read.set}). Check the question paper."
                    ) to Warn
                set.isEmpty() && read.set.contains('?') -> "The set code couldn't be read (${read.set}). Check the question paper." to Warn
                set.isEmpty() -> "This exam has no set ${read.set}. Check the question paper." to Warn
                set.length < digits -> "Enter $digits digits" to Muted
                else -> "This exam has no set $set" to Bad
            }
            if (note != null) Text(note.first, color = note.second, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
        }

        // two answers filled, on an exam whose teacher chooses on each sheet: which counts, looking at the paper
        if (choose.isNotEmpty()) {
            val labels = b.layout.optionLabels()
            Text("Two answers filled: which one counts?", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
            choose.forEach { q ->
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Q${q + 1}", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        read.marks[q].multi.forEach { o -> Chip(labels.getOrElse(o) { "${o + 1}" }, picks[q] == o, { onPick(q, o) }) }
                        Chip("Neither", picks[q] == NEITHER, { onPick(q, NEITHER) })
                    }
                }
            }
            val left = choose.filter { it !in picks }.map { "Q${it + 1}" }
            if (left.isNotEmpty()) Text(
                "Choose one for ${andList(left)}, or save it to check later",
                color = Warn, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp),
            )
        }

        // a light mark read on one scan and not the other is the same paper; an answer changed into another, two papers
        var sameSheet = true
        if (other != null) {
            val was = b.marks(other)
            val d = b.diff(read.marks, was)
            sameSheet = d.samePaper
            val then = b.points(other)
            val scores = if (then != null && points != null) "that scan ${b.scoreText(then)}, this one ${b.scoreText(points)}" else null
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(WarnSoft).padding(12.dp)) {
                Text(if (taken != null) "Roll $roll is scanned already" else "Like a sheet scanned already", color = Warn, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                val who = if (taken != null) listOfNotNull(b.nameOf(taken), scores).joinToString(" · ") else scores?.replaceFirstChar { it.uppercase() }
                if (who != null) Text(who, color = Ink, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp))
                Text(sameSheetText(d, read.marks, was, b.layout.optionLabels(), roll = taken != null), color = Ink, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }

        Spacer(Modifier.height(14.dp))
        // two papers with one roll: whose is this one, by the name written on it
        val whose = b.students.firstOrNull { it.roll == roll }?.name?.trim()?.substringBefore(' ')?.takeIf { it.isNotEmpty() } ?: "roll $roll"
        when {
            other == null -> PrimaryButton("Save", onSave, enabled = rollOk && setOk && chosen)
            sameSheet -> {
                PrimaryButton("Replace the earlier scan", { onReplace(other) }, enabled = setOk && chosen)
                if (taken != null) SecondaryButton("Change the roll", { typeAnother() }, Modifier.fillMaxWidth().padding(top = 8.dp))
                else SecondaryButton("It's another sheet", onSave, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = setOk && chosen)
            }
            else -> {
                PrimaryButton("Change the roll", { typeAnother() })
                SecondaryButton("This one is $whose's", { onMine(other) }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = setOk && chosen)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            if (canLater) TextButton(onClick = onLater, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Save, check later", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            // two papers: replacing the earlier scan is seldom right, so it's the smallest choice
            if (other != null && !sameSheet) TextButton(onClick = { onReplace(other) }, enabled = setOk && chosen, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Replace that scan", color = if (setOk && chosen) Ink else Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onDiscard, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Don't save", color = Bad, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SetField(set: String, digits: Int, label: String, onSet: (String) -> Unit) = OutlinedTextField(
    value = set, onValueChange = { onSet(it.filter(Char::isDigit).take(digits)) }, label = { Text(label) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
    colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 8.dp).fillMaxWidth(),
)
