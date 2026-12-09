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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.Warn

/**
 * A sheet filled in with an exam's right answers, read as its answer key. [answers]: each question's, or -1 where
 * its bubbles were left empty ([empty]) or more than one was filled ([twice]), for the teacher to tap in after.
 * [set]: the set code read in full, [NO_SET] on an exam without set codes, or null when it couldn't be read
 * ([setRead]: as read, "1?3").
 */
class KeyRead(val answers: IntArray, val empty: List<Int>, val twice: List<Int>, val set: String?, val setRead: String) {
    /** How many answers were read. */
    val count: Int get() = answers.count { it >= 0 }
}

/** Sheet [read], filled in with the right answers, as exam [b]'s answer key. */
fun keyFromRead(b: ExamBundle, read: SheetRead): KeyRead {
    val marks = List(b.n) { q -> read.marks.getOrNull(q)?.v ?: Mark.BLANK }
    return KeyRead(
        answers = IntArray(b.n) { q -> marks[q].takeIf { it in 0 until b.exam.options } ?: -1 },
        empty = marks.indices.filter { q -> marks[q] == Mark.BLANK },
        twice = marks.indices.filter { q -> marks[q] == Mark.DOUBLE },
        set = when {
            !b.exam.setCode -> NO_SET
            read.set.length == 3 && read.set.all(Char::isDigit) -> read.set
            else -> null
        },
        setRead = read.set,
    )
}

/** Where a key scanned from a sheet came from, as its key row says. */
const val KEY_SCANNED = "scan"

/** The set whose key sheet was just scanned, handed back to the answer key screen to show it. */
const val KEY_SET = "scanned-key-set"

/** What the key scanner says under its title: how many sets have answers, or whether the key has any. */
fun keyCount(b: ExamBundle): String {
    fun has(set: String) = b.key(set)?.any { it >= 0 } == true
    return when {
        b.exam.setCode -> "Sets with answers: ${b.sets.count(::has)} of ${b.sets.size}"
        has(NO_SET) -> "Its answers take the place of the key's"
        else -> "A sheet filled in with the right answers"
    }
}

/** "7", "7 and 12", "7, 12 and 14": questions by number. */
fun questionNumbers(qs: List<Int>): String {
    val n = qs.map { "${it + 1}" }
    return if (n.size <= 2) n.joinToString(" and ") else n.dropLast(1).joinToString(", ") + " and " + n.last()
}

/**
 * A key sheet just read, over the camera: how many answers it read, the gaps to tap in after (questions left
 * empty or filled twice), and on an exam with set codes, which set it's for: the exam's sets, and the set read
 * when it's a new one, to add. [set]: the set chosen (at first, the one read). Using it fills that set's answers,
 * in place of any there; [onAgain] reads the sheet again.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyCard(b: ExamBundle, read: KeyRead, set: String?, onSet: (String) -> Unit, onUse: () -> Unit, onAgain: () -> Unit) {
    val codes = b.exam.setCode
    val isNew = codes && set != null && set !in b.sets
    val has = set != null && b.key(set)?.any { it >= 0 } == true
    val band = Brush.horizontalGradient(listOf(ScanPhase.FOUND.from, ScanPhase.FOUND.to))
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White)
            .drawWithContent { drawContent(); drawRect(band, size = Size(size.width, 6.dp.toPx())) }
            .verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp, top = 22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (codes && set != null) "Set $set's answer key" else "The answer key", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(if (read.count == b.n) "All ${b.n} answers read" else "${read.count} of ${b.n} answers read", color = Muted, fontSize = 14.sp)
            }
            Text("${read.count}/${b.n}", color = if (read.count == b.n) Brand else Ink, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
        }
        val gaps = listOfNotNull(
            read.empty.takeIf { it.isNotEmpty() }?.let { "Left empty: ${questionNumbers(it)}" },
            read.twice.takeIf { it.isNotEmpty() }?.let { "Two filled: ${questionNumbers(it)}" },
        )
        if (gaps.isNotEmpty()) {
            Text(gaps.joinToString(" · "), color = Warn, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
            Text("You tap ${if (read.count == b.n - 1) "that answer" else "those answers"} in after.", color = Muted, fontSize = 14.sp)
        }

        if (codes) {
            Text("Set code", color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 16.dp))
            val shown = (b.sets + listOfNotNull(read.set?.takeIf { it !in b.sets })).distinct()
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { code -> Chip(if (code in b.sets) code else "$code · new", set == code, { onSet(code) }) }
            }
            val note = when {
                set == null -> "The set code couldn't be read (${read.setRead}): which set is it?" to Warn
                isNew -> "A new set: it's added with these answers." to Muted
                has -> "Set $set has answers already: these take their place." to Warn
                else -> null
            }
            if (note != null) Text(note.first, color = note.second, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
        } else if (has) {
            Text("The key has answers already: these take their place.", color = Warn, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        }

        Spacer(Modifier.height(14.dp))
        PrimaryButton(
            when {
                isNew -> "Add set $set"
                has -> if (codes) "Replace set $set's answers" else "Replace the answers"
                else -> "Use as the key"
            },
            onUse, enabled = set != null && read.count > 0,
        )
        TextButton(onClick = onAgain, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 48.dp)) {
            Text("Scan again", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
