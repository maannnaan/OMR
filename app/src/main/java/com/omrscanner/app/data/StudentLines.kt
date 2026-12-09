package com.omrscanner.app.data

import com.omrscanner.app.data.db.StudentEntity

/**
 * A class list as it's typed or pasted, one student per line: the roll first when the school has its own
 * numbers ("105 Rahim Uddin", "105, Rahim Uddin", a numbered list's "5. Rahim Uddin", or a spreadsheet's row,
 * "105⇥Rahim Uddin"), else just the name, which takes the roll after the line before's (the first line's is 1).
 * Bangla digits count as digits. Rolls are written with the sheet's digits ("7" → "007").
 */
object StudentLines {
    /** What's wrong with a class list: a roll on two lines, or one with more digits than the sheet's roll has. */
    sealed interface Problem {
        data class Twice(val roll: String) : Problem
        data class TooLong(val roll: String, val digits: Int) : Problem
    }

    /** A class list read: its students as (roll, name), in its order, and the first [problem] in it, if any. */
    data class Parsed(val students: List<Pair<String, String>>, val problem: Problem?)

    /** What may stand between a roll and the name after it, besides spaces and tabs. */
    private const val MARKS = ",;:.)|-–—"

    /** The longest roll read as a number; no sheet's roll comes near it. */
    private const val MOST = 12

    private fun Char.digit(): Boolean = this in '0'..'9' || this in '০'..'৯'
    private fun ascii(s: String) = buildString { s.forEach { append(if (it in '০'..'৯') '0' + (it - '০') else it) } }

    /** [text] read for a sheet whose roll has [digits] digits (0: none on the sheet, so a roll can be any length). */
    fun parse(text: String, digits: Int): Parsed {
        val read = ArrayList<Pair<String, String>>()
        var next = 1L
        var problem: Problem? = null
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val (lead, name) = split(line)
            val roll = lead?.let { ascii(it).trimStart('0').ifEmpty { "0" } } ?: next.toString()
            if (roll.length > maxOf(digits, if (digits == 0) MOST else 0)) {
                if (problem == null) problem = Problem.TooLong(roll, digits)
            } else next = roll.toLong() + 1
            read += roll to name
        }
        val width = if (digits > 0) digits else read.maxOfOrNull { it.first.length } ?: 1
        val students = read.map { (r, n) -> r.padStart(width, '0') to n }
        if (problem == null) {
            val seen = HashSet<String>()
            problem = students.firstOrNull { !seen.add(it.first) }?.let { Problem.Twice(it.first) }
        }
        return Parsed(students, problem)
    }

    private fun String.number() = isNotEmpty() && all { it.digit() }

    /**
     * A line's roll (null when it has none) and name. A roll is a number the line starts with, then a space, a
     * mark such as "," or ".", or nothing; when two come first ("1. 105 Rahim": a list's own numbering, then
     * the roll), the one next to the name. A spreadsheet's row is split at its tabs: its first cell that isn't
     * a number is the name, and the roll is the number before it, else the first one after it ("Rahim⇥105");
     * other cells, such as a phone number, are left out.
     */
    private fun split(line: String): Pair<String?, String> {
        if ('\t' in line) {
            val cells = line.split('\t').map { it.trim { c -> c.isWhitespace() || c in MARKS } }.filter { it.isNotEmpty() }
            val at = cells.indexOfFirst { !it.number() }
            if (at < 0) return cells.lastOrNull() to ""
            return (cells.take(at).lastOrNull() ?: cells.drop(at + 1).firstOrNull { it.number() }) to cells[at]
        }
        var rest = line
        var roll: String? = null
        while (true) {
            val lead = rest.takeWhile { it.digit() }
            val after = rest.drop(lead.length)
            if (lead.isEmpty() || !(after.isEmpty() || after[0].isWhitespace() || after[0] in MARKS)) break
            roll = lead
            rest = after.trimStart { it.isWhitespace() || it in MARKS }
        }
        return roll to rest.trim()
    }

    /**
     * A class list as the editor shows it: just the names when the rolls count 1, 2, 3… in order (as a list
     * made here does), else "roll name" on each line, so reading it back gives the same list.
     */
    fun format(students: List<StudentEntity>): String {
        val counting = students.withIndex().all { (i, s) -> s.roll.trimStart('0').ifEmpty { "0" } == "${i + 1}" } &&
            students.all { s -> s.name.isNotBlank() && !s.name.first().digit() }
        return students.joinToString("\n") { s -> if (counting) s.name else listOf(s.roll, s.name.trim()).filter { it.isNotEmpty() }.joinToString(" ") }
    }

    /**
     * [from]'s students for a new exam, with the roll digits that fits them all (3 at least, as a sheet made
     * here has): rolls not read as numbers are left out.
     */
    fun copyOf(from: List<StudentEntity>): Pair<Int, List<Pair<String, String>>> {
        val rolls = from.filter { s -> s.roll.isNotEmpty() && s.roll.all(Char::isDigit) }.map { it.roll.trimStart('0').ifEmpty { "0" } to it.name }
        val digits = maxOf(3, rolls.maxOfOrNull { it.first.length } ?: 0)
        return digits to rolls.map { (r, n) -> r.padStart(digits, '0') to n }
    }

    /** A name the app gave, not the teacher: "Student 5", "Roll 105". */
    private val madeUp = Regex("""(Student|Roll) \d+""")

    /** An earlier exam's class list, to start another exam's from: its exam's id, class ("" when not set) and name. */
    data class ClassList(val examId: Long, val className: String, val exam: String, val students: List<StudentEntity>) {
        /** Whose list it is, in short: "Class 10 · 28", or the exam's name when it has no class. */
        val label: String get() = "${className.ifEmpty { exam }} · ${students.size}"

        /** Whose list it is, in full: "Class 10 · Physics weekly test · 28 students". */
        val detail: String get() = listOf(className, exam, "${students.size} student${if (students.size == 1) "" else "s"}")
            .filter { it.isNotEmpty() }.distinct().joinToString(" · ")
    }

    /**
     * The class lists among [bundles] with names in them, newest exam first, each list once however many exams
     * have it, and neither exam [except]'s nor one the same as it. At most [most].
     */
    fun classLists(bundles: List<ExamBundle>, except: Long? = null, most: Int = 4): List<ClassList> {
        fun ExamBundle.list() = students.map { it.roll.trimStart('0') to it.name.trim() }
        val seen = HashSet<List<Pair<String, String>>>()
        bundles.firstOrNull { it.exam.id == except }?.let { seen.add(it.list()) }
        return bundles.asSequence()
            // named by the teacher, with rolls a sheet can have (see copyOf)
            .filter { b -> b.exam.id != except && b.students.any { s -> s.name.isNotBlank() && !madeUp.matches(s.name.trim()) && s.roll.number() } }
            .sortedByDescending { it.exam.createdAt }
            .filter { b -> seen.add(b.list()) }
            .take(most)
            .map { b -> ClassList(b.exam.id, b.exam.className.trim(), b.exam.title.trim(), b.students) }
            .toList()
    }
}
