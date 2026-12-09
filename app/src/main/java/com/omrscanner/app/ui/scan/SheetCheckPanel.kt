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
 * The codes [read] could be when one of its columns has two bubbles filled ([alt]: "column:digits", as the
 * reader gives it): one for each digit. Only ones read in full.
 */
fun twoBubbleChoices(read: String, alt: String): List<String> {
    val col = alt.substringBefore(':', "").toIntOrNull() ?: return emptyList()
    if (col !in read.indices || read[col] != '?') return emptyList()
    return alt.substringAfter(':').map { d -> read.substring(0, col) + d + read.substring(col + 1) }.filter { c -> c.all(Char::isDigit) }
}

/** A question with two answers left as it is: neither counts (no marks for it), and the sheet is checked. */
const val NEITHER = Mark.DOUBLE

/** [marks] with the teacher's [picks] put in: question → the answer that counts, or [NEITHER]. */
fun withPicks(marks: List<Mark>, picks: Map<Int, Int>): List<Mark> =
    marks.mapIndexed { q, m -> picks[q]?.takeIf { it >= 0 }?.let { Mark(it, fixed = true) } ?: m }

/** The few answers that may read differently on the same sheet scanned again. */
const val SAME_SHEET = 3

/**
 * How a sheet held back from saving shows over the camera: violet ([ScanPhase.AGAIN]) when its roll's earlier
 * scan is this same sheet (the same answers, or a few read differently), red ([ScanPhase.FIX]) when something on
 * it is to be put right: its roll or set, a question with two answers to choose between, or another student's roll.
 */
fun heldLookOf(b: ExamBundle, read: SheetRead): ScanPhase {
    val earlier = if (b.rollOk(read.roll)) b.rollTaken(read.roll) else null
    return if (earlier != null && b.answersDiffer(read.marks, b.marks(earlier)) <= SAME_SHEET) ScanPhase.AGAIN else ScanPhase.FIX
}

/**
 * A sheet held back from saving, shown while the teacher still has it in hand. Its roll and set can be put
 * right, with what's wrong said as they're typed or picked, and on an exam whose teacher chooses on each sheet,
 * the answer that counts for each question with two filled. No two sheets share a roll: when another sheet has
 * this one's, the panel offers to replace that scan (the same student scanned again) or to change the roll
 * (another student's sheet), the likelier first, and it can't be saved beside the other.
 * [roll], [set] and [picks]: as the teacher has them now. [look]: its colour, as the screen has it (see [heldLookOf]).
 * [typeRoll]: the roll box opens with the keyboard.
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
) {
    // what the panel asks for is settled by what was read, so a field doesn't vanish while it's being typed in
    val askRoll = b.exam.rollDigits > 0 && (!b.rollOk(read.roll) || b.sheetWithRoll(read.roll) != null)
    val askSet = !b.setOk(read.set)
    val choose = b.toChoose(read.marks)
    val chosen = choose.all { it in picks }
    val student = b.student(roll)
    val rollOk = b.rollOk(roll)
    val setOk = b.setOk(set)
    val taken = if (rollOk) b.sheetWithRoll(roll) else null
    // saved to check later only under a roll no other sheet has
    val canLater = b.rollTaken(b.rollToKeep(roll, read.roll)) == null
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
                    "Not saved yet",
                )
                Text(known.joinToString(" · "), color = Muted, fontSize = 14.sp)
            }
            if (points != null) Text(b.scoreText(points), color = Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
        }

        if (askRoll) {
            val digits = b.students.firstOrNull()?.roll?.length ?: b.exam.rollDigits
            val two = twoBubbleChoices(read.roll, read.rollAlt)
            OutlinedTextField(
                value = roll, onValueChange = { onRoll(it.filter(Char::isDigit).take(digits)) }, label = { Text("Roll") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                colors = fieldColors(), shape = RoundedCornerShape(12.dp), modifier = Modifier.padding(top = 14.dp).fillMaxWidth().focusRequester(focus),
            )
            val (note, tone) = when {
                roll.isEmpty() && two.isNotEmpty() -> "Two bubbles are filled: it could be ${two.joinToString(" or ")}" to Warn
                roll.isEmpty() && read.roll.contains('?') -> "Read as ${read.roll}: a digit couldn't be read" to Warn
                roll.length < digits -> "Enter $digits digits" to Muted
                student == null -> "Roll $roll isn't on the student list" to Bad
                taken != null -> nameOf(student) to Warn   // the box below says the rest
                else -> "✓ ${nameOf(student)}" to Brand
            }
            Text(note, color = tone, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
            // the rolls two filled bubbles make, then the students not scanned yet, the ones most like what was read first
            fun alike(r: String) = r.indices.count { i -> read.roll.getOrNull(i) == r[i] }
            val choices = (two.mapNotNull { b.student(it) } + b.unmatched.sortedWith(compareByDescending<StudentEntity> { alike(it.roll) }.thenBy { it.roll }))
                .distinctBy { it.roll }.take(12)
            if (choices.isNotEmpty()) {
                LazyRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(choices) { st -> Chip("${st.roll} · ${st.name.substringBefore(' ')}", roll == st.roll, { onRoll(st.roll) }) }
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
                val likely = twoBubbleChoices(read.set, read.setAlt).filter { b.key(it) != null }.ifEmpty { b.sets.filter { pattern.matches(it) } }
                val shown = (likely.sortedByDescending { pointsFor(it) ?: 0.0 } + b.sets).distinct().take(6)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    shown.forEach { code -> Chip("$code · ${b.scoreText(pointsFor(code))}", set == code, { onSet(code) }) }
                }
                if (b.sets.size > shown.size) SetField(set, digits, "Or type the set code", onSet)
            } else {
                SetField(set, digits, "Set code", onSet)
            }
            val note = when {
                setOk -> null
                set.isEmpty() && read.set.contains('?') && read.setAlt.isNotEmpty() -> "Two bubbles are filled in the set code (${read.set}). Check the question paper." to Warn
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
                "Choose one for ${if (left.size == 1) left[0] else left.dropLast(1).joinToString(", ") + " and " + left.last()}, or save it to check later",
                color = Warn, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp),
            )
        }

        // a few answers read differently is the same sheet scanned again; many, another student's
        var sameSheet = true
        if (taken != null) {
            val was = b.marks(taken)
            val differ = b.answersDiffer(read.marks, was)
            sameSheet = differ <= SAME_SHEET
            val earlier = b.points(taken)
            Column(Modifier.padding(top = 14.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(WarnSoft).padding(12.dp)) {
                Text("Roll $roll is scanned already", color = Warn, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    b.nameOf(taken) + if (earlier != null && points != null) " · that scan ${b.scoreText(earlier)}, this one ${b.scoreText(points)}" else "",
                    color = Ink, fontSize = 14.sp, modifier = Modifier.padding(top = 2.dp),
                )
                Text(
                    when {
                        differ == 0 -> "The same answers: it's the same sheet, scanned again."
                        differ <= 3 -> "${plural(differ, "answer")} read differently: most likely the same sheet."
                        else -> "$differ answers differ: most likely another student's sheet, with this roll filled in."
                    },
                    color = Ink, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        when {
            taken == null -> PrimaryButton("Save", onSave, enabled = rollOk && setOk && chosen)
            sameSheet -> {
                PrimaryButton("Replace the earlier scan", { onReplace(taken) }, enabled = setOk && chosen)
                SecondaryButton("Change the roll", { typeAnother() }, Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            else -> {
                PrimaryButton("Change the roll", { typeAnother() })
                SecondaryButton("Replace the earlier scan", { onReplace(taken) }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = setOk && chosen)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            if (canLater) TextButton(onClick = onLater, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Text("Save, check later", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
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
