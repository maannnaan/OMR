package com.omrscanner.app.data

import java.math.BigDecimal
import java.math.RoundingMode

/** One student's line on the result sheet: their roll and name, how their answers went, their marks and their place. */
data class ResultLine(
    val roll: String,
    /** The student's name on the class list, or "" when it has none for this roll. */
    val name: String,
    val right: Int,
    val wrong: Int,
    val blank: Int,
    val multi: Int,
    val score: Double,
    /** 1 for the highest marks. Equal marks share a place, and the next is skipped: 1, 2, 2, 4. */
    val position: Int,
)

/**
 * An exam's results as the result sheet shows them: [heading] at the top ("পিথাগোরাস" unless changed), the
 * exam's [title] and [details], its [fullMarks], and a line for each marked sheet, in [lines]' order.
 */
data class ResultSheet(
    val heading: String,
    val title: String,
    val details: String,
    val fullMarks: Double,
    val lines: List<ResultLine>,
) {
    /** Whether any line has a name: with no class list, the sheet leaves the column out. */
    val names: Boolean get() = lines.any { it.name.isNotEmpty() }
    val highest: Double? get() = lines.maxOfOrNull { it.score }
    val average: Double? get() = if (lines.isEmpty()) null else lines.sumOf { it.score } / lines.size

    /** The lines page by page: [FIRST] on the first page, under the heading, then up to [NEXT] on each page after. */
    val pages: List<List<ResultLine>> get() =
        if (lines.size <= FIRST) listOf(lines) else listOf(lines.take(FIRST)) + lines.drop(FIRST).chunked(NEXT)

    companion object {
        const val HEADING = "পিথাগোরাস"
        /** Lines on the first page, and on each page after it (see ResultSheetPdf). */
        const val FIRST = 28
        const val NEXT = 34

        /**
         * Exam [b]'s marked sheets: [byPosition], highest marks first (then by roll), else by roll. Sheets waiting
         * for their answer key can't be marked, so they aren't on it. [heading]: the line above the exam's name;
         * [date]: the day, as printed after the exam's details.
         */
        fun of(b: ExamBundle, byPosition: Boolean, heading: String, date: String): ResultSheet {
            val marked = b.sheets.mapNotNull { s ->
                val key = b.key(s.setCode)
                val marks = b.marks(s)
                val t = b.tally(marks, key) ?: return@mapNotNull null
                val p = b.points(marks, key) ?: return@mapNotNull null
                Triple(s, t, p)
            }
            val scores = marked.map { it.third }
            val names = b.students.associate { it.roll to it.name.trim() }
            val lines = marked.map { (s, t, p) ->
                ResultLine(
                    roll = s.roll, name = names[s.roll].orEmpty(),
                    right = t.right, wrong = t.wrong, blank = t.blank, multi = t.multi,
                    score = p, position = 1 + scores.count { it > p },
                )
            }
            // rolls in number order; one not read in full ("02?") after them
            val byRoll = compareBy<ResultLine>({ it.roll.toIntOrNull() ?: Int.MAX_VALUE }, { it.roll })
            val e = b.exam
            val details = listOfNotNull(
                e.className.trim().ifEmpty { null },
                if (b.n == 1) "1 question" else "${b.n} questions",
                e.pyExamCode?.let { "Exam ID $it" },
                b.marksWrong.takeIf { it > 0 }?.let { "${fmtMarks(it)} off for a wrong answer" },
                date.ifBlank { null },
            ).joinToString(" · ")
            return ResultSheet(
                heading = heading.trim().ifEmpty { HEADING }, title = e.title.trim(), details = details, fullMarks = b.maxPoints,
                lines = lines.sortedWith(if (byPosition) compareBy<ResultLine> { it.position }.then(byRoll) else byRoll),
            )
        }
    }
}

/** "1st", "2nd", "3rd", "4th", "11th", "21st", "112th". */
fun ordinal(n: Int): String = "$n" + when {
    n % 100 in 11..13 -> "th"
    n % 10 == 1 -> "st"
    n % 10 == 2 -> "nd"
    n % 10 == 3 -> "rd"
    else -> "th"
}

/** "21.4", "21": an average, to one place. */
fun fmtAverage(v: Double): String = BigDecimal.valueOf(v).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
