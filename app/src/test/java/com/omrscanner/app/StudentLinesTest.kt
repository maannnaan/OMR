package com.omrscanner.app

import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.ExamChoices
import com.omrscanner.app.data.StudentLines
import com.omrscanner.app.data.StudentLines.Problem
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.data.db.StudentEntity
import com.omrscanner.app.ui.exams.summary
import com.omrscanner.app.ui.exams.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StudentLinesTest {
    private fun parse(text: String, digits: Int = 3) = StudentLines.parse(text, digits)

    @Test fun namesAloneAreNumberedInOrder() {
        val p = parse("Rahim Uddin\n\n  Fatema Akter  \nTanvir Hasan\n")
        assertEquals(listOf("001" to "Rahim Uddin", "002" to "Fatema Akter", "003" to "Tanvir Hasan"), p.students)
        assertNull(p.problem)
    }

    @Test fun aLineCanStartWithItsRollHoweverItIsSeparated() {
        val p = parse("105 Rahim Uddin\n106, Fatema Akter\n107\tTanvir Hasan\n5. Nusrat Jahan\n7) Sakib Hossain\n8 - Maliha Rahman\n9: Arif\n10;Imran")
        assertEquals(
            listOf(
                "105" to "Rahim Uddin", "106" to "Fatema Akter", "107" to "Tanvir Hasan", "005" to "Nusrat Jahan",
                "007" to "Sakib Hossain", "008" to "Maliha Rahman", "009" to "Arif", "010" to "Imran",
            ),
            p.students,
        )
        assertNull(p.problem)
    }

    @Test fun aListsOwnNumberingBeforeTheRollIsLeftOut() {
        assertEquals(listOf("105" to "Rahim Uddin", "212" to "Fatema Akter"), parse("1. 105 Rahim Uddin\n2) 212, Fatema Akter").students)
    }

    @Test fun spreadsheetRowsGiveTheirRollAndName() {
        val p = parse("1\t105\tRahim Uddin\t01711000000\nFatema Akter\t106\n107\tTanvir Hasan\t\n\t108\t Nusrat Jahan ")
        assertEquals(listOf("105" to "Rahim Uddin", "106" to "Fatema Akter", "107" to "Tanvir Hasan", "108" to "Nusrat Jahan"), p.students)
        assertNull(p.problem)
        // a row without a number takes the next roll
        assertEquals(listOf("109" to "Maliha", "110" to "Sakib Hossain"), parse("109 Maliha\nSakib Hossain\tClass 10").students)
    }

    @Test fun aNameWithoutARollTakesTheNextOne() {
        assertEquals(listOf("105" to "Rahim", "106" to "Fatema", "107" to "Tanvir", "201" to "Nusrat", "202" to "Sakib"), parse("105 Rahim\nFatema\nTanvir\n201 Nusrat\nSakib").students)
    }

    @Test fun digitsRunningIntoTheNameAreNotARoll() {
        assertEquals(listOf("001" to "2Pac Shakur", "002" to "3rd row"), parse("2Pac Shakur\n3rd row").students)
    }

    @Test fun aRollAloneIsAStudentWithoutAName() {
        assertEquals(listOf("105" to "", "106" to ""), parse("105\n106").students)
    }

    @Test fun banglaDigitsAreRolls() {
        assertEquals(listOf("105" to "রহিম উদ্দিন", "106" to "ফাতেমা"), parse("১০৫ রহিম উদ্দিন\n১০৬, ফাতেমা").students)
    }

    @Test fun rollsAreWrittenWithTheSheetsDigits() {
        assertEquals(listOf("0007" to "Rahim", "0012" to "Fatema"), parse("007 Rahim\n12 Fatema", digits = 4).students)
        // no roll on the sheet: as long as the longest
        assertEquals(listOf("005" to "Rahim", "105" to "Fatema"), parse("5 Rahim\n105 Fatema", digits = 0).students)
    }

    @Test fun aRollOnTwoLinesIsAProblem() {
        assertEquals(Problem.Twice("105"), parse("105 Rahim\n106 Fatema\n105 Tanvir").problem)
        assertEquals(Problem.Twice("005"), parse("5 Rahim\n005 Fatema").problem)
        // the second line takes 2, then a line says 2 as well
        assertEquals(Problem.Twice("002"), parse("1 Rahim\nFatema\n2 Tanvir").problem)
    }

    @Test fun aRollLongerThanTheSheetsIsAProblem() {
        val p = parse("101 Rahim\n1024 Fatema\n103 Tanvir")
        assertEquals(Problem.TooLong("1024", 3), p.problem)
        assertEquals(3, p.students.size)
        assertNull(parse("1024 Fatema", digits = 4).problem)
        // with no roll on the sheet, only a roll longer than any could be
        assertNull(parse("123456789012 Rahim", digits = 0).problem)
        assertEquals(Problem.TooLong("1234567890123", 0), parse("1234567890123 Rahim", digits = 0).problem)
    }

    @Test fun theLineUnderTheListSaysWhatItRead() {
        assertEquals("No students yet", parse("").summary())
        assertEquals("1 student · roll 105", parse("105 Rahim").summary())
        assertEquals("3 students · rolls 009 to 105", parse("105 Rahim\n9 Fatema\n10 Tanvir").summary())
    }

    @Test fun problemsAreSaidPlainly() {
        val exam = ExamEntity.draft("Physics", 30, 4, "ABC", 30, 1, "")
        assertEquals("Roll 105 is on two lines.", Problem.Twice("105").text(exam, locked = false))
        assertEquals("Roll 1024 has 4 digits, but the sheet's roll has 3.", Problem.TooLong("1024", 3).text(exam, locked = false))
        assertEquals(
            "Roll 1024 has 4 digits, but the sheet's roll has 3, and that can't change now that sheets are scanned.",
            Problem.TooLong("1024", 3).text(exam, locked = true),
        )
        assertEquals("Roll 123456789 has 9 digits; a roll on the sheet has 8 at most.", Problem.TooLong("123456789", 3).text(exam, locked = false))
    }

    private fun student(roll: String, name: String) = StudentEntity(examId = 1, roll = roll, name = name)

    @Test fun aListCountingFromOneShowsJustItsNames() {
        val list = listOf(student("001", "Rahim Uddin"), student("002", "Fatema Akter"))
        assertEquals("Rahim Uddin\nFatema Akter", StudentLines.format(list))
        assertEquals(list.map { it.roll to it.name }, parse(StudentLines.format(list)).students)
    }

    @Test fun aListWithItsOwnRollsShowsThem() {
        val list = listOf(student("105", "Rahim Uddin"), student("106", ""), student("107", "2Pac"))
        assertEquals("105 Rahim Uddin\n106\n107 2Pac", StudentLines.format(list))
        assertEquals(list.map { it.roll to it.name }, parse(StudentLines.format(list)).students)
        // counting from one, but a name starts with digits, so it would be read as a roll
        assertEquals("001 Rahim\n002 3rd", StudentLines.format(listOf(student("001", "Rahim"), student("002", "3rd"))))
    }

    @Test fun aCopiedClassKeepsItsRollsWithRoomForTheLongest() {
        assertEquals(3 to listOf("001" to "Rahim", "002" to "Fatema"), StudentLines.copyOf(listOf(student("01", "Rahim"), student("02", "Fatema"))))
        assertEquals(5 to listOf("00105" to "Rahim", "20231" to "Fatema"), StudentLines.copyOf(listOf(student("105", "Rahim"), student("20231", "Fatema"))))
        // a roll that isn't a number can't be printed on a sheet
        assertEquals(3 to listOf("007" to "Rahim"), StudentLines.copyOf(listOf(student("007", "Rahim"), student("A-12", "Fatema"))))
    }

    private fun exam(id: Long, createdAt: Long, className: String, vararg names: String) = ExamBundle(
        ExamEntity(id = id, title = "Exam $id", className = className, date = "", createdAt = createdAt),
        names.mapIndexed { i, n -> StudentEntity(examId = id, roll = (101 + i).toString(), name = n) }, emptyList(), emptyList(),
    )

    @Test fun classListsAreTheNamedOnesNewestFirstEachOnce() {
        val tenA = exam(1, 10, "Class 10", "Rahim", "Fatema")
        val nine = exam(2, 20, "Class 9", "Tanvir", "Nusrat", "Sakib")
        val tenAAgain = exam(3, 30, "Class 10", "Rahim", "Fatema")
        val madeUp = exam(4, 40, "", "Student 1", "Student 2")
        val untitled = exam(5, 50, "", "Maliha")
        val lists = StudentLines.classLists(listOf(tenA, nine, tenAAgain, madeUp, untitled))
        assertEquals(listOf(5L, 3L, 2L), lists.map { it.examId })
        assertEquals(listOf("Exam 5 · 1", "Class 10 · 2", "Class 9 · 3"), lists.map { it.label })
        assertEquals("Class 9 · Exam 2 · 3 students", lists[2].detail)
        assertEquals(listOf(5L, 3L), StudentLines.classLists(listOf(tenA, nine, tenAAgain, untitled), most = 2).map { it.examId })
        // an exam's own list isn't offered to it, nor another exam's that's the same
        assertEquals(listOf(5L, 2L), StudentLines.classLists(listOf(tenA, nine, tenAAgain, untitled), except = 1).map { it.examId })
        // nor one whose rolls aren't numbers, which no sheet can have
        val lettered = ExamBundle(
            ExamEntity(id = 6, title = "Exam 6", className = "", date = "", createdAt = 60),
            listOf(StudentEntity(examId = 6, roll = "A-12", name = "Puja Saha")), emptyList(), emptyList(),
        )
        assertEquals(listOf(5L, 3L, 2L), StudentLines.classLists(listOf(tenA, nine, tenAAgain, madeUp, untitled, lettered)).map { it.examId })
    }

    @Test fun makeAnExamRemembersTheLastChoices() {
        val c = ExamChoices(questions = 50, options = 5, letters = "BANGLA", sets = 4, students = 42)
        assertEquals(c, ExamChoices.decode(c.encode()))
        assertEquals(ExamChoices(), ExamChoices.decode(null))
        assertEquals(ExamChoices(questions = 25), ExamChoices.decode("25,9,XYZ,0"))
    }
}
