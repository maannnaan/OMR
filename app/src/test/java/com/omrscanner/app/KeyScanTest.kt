package com.omrscanner.app

import com.omrscanner.app.data.db.AnswerKeyEntity
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Mark
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.ui.scan.SheetRead
import com.omrscanner.app.ui.scan.keyCount
import com.omrscanner.app.ui.scan.keyFromRead
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeyScanTest {
    private val sets = Samples.bundle(1, "Physics", 28, listOf("101", "102", "103"), keyed = false, scanned = 0)
    private val oneSet = Samples.bundle(2, "Chemistry", 28, listOf("101"), keyed = false, scanned = 0)
    private val right = List(30) { q -> Mark(q % 4) }

    private fun read(set: String, marks: List<Mark>) = SheetRead("???", "", set, "", marks)

    @Test fun aKeySheetGivesEveryAnswerAndItsSet() {
        val k = keyFromRead(sets, read("102", right))
        assertArrayEquals(IntArray(30) { it % 4 }, k.answers)
        assertEquals(30, k.count)
        assertEquals("102", k.set)
        assertEquals(emptyList<Int>(), k.empty)
        assertEquals(emptyList<Int>(), k.twice)
    }

    @Test fun questionsLeftEmptyOrFilledTwiceAreGaps() {
        val marks = right.mapIndexed { q, m -> when (q) { 3 -> Mark(Mark.BLANK); 9, 20 -> Mark(Mark.DOUBLE, listOf(0, 1)); 15 -> Mark(2, erased = 1); else -> m } }
        val k = keyFromRead(sets, read("101", marks))
        assertEquals(listOf(3), k.empty)
        assertEquals(listOf(9, 20), k.twice)
        assertEquals(listOf(-1, -1, -1), listOf(k.answers[3], k.answers[9], k.answers[20]))
        // a lighter mark taken as rubbed out leaves the answer as it is
        assertEquals(2, k.answers[15])
        assertEquals(27, k.count)
    }

    @Test fun aSetCodeNotReadInFullIsAskedFor() {
        val k = keyFromRead(sets, read("1?2", right))
        assertNull(k.set)
        assertEquals("1?2", k.setRead)
        // a set the exam doesn't have yet is still the set read: it's offered as a new one
        assertEquals("105", keyFromRead(sets, read("105", right)).set)
    }

    @Test fun anExamWithoutSetCodesHasOneKey() {
        assertEquals(NO_SET, keyFromRead(oneSet, read("", right)).set)
    }

    @Test fun aSheetWithFewerQuestionsLeavesTheRestAsGaps() {
        val k = keyFromRead(sets, read("103", right.take(25)))
        assertEquals((25 until 30).toList(), k.empty)
        assertEquals(25, k.count)
    }

    @Test fun theScannerSaysHowManySetsHaveAnswers() {
        assertEquals("Sets with answers: 0 of 3", keyCount(sets))
        val one = sets.copy(keyRows = sets.keyRows.map { if (it.setCode == "102") it.copy(answers = KeyCodec.encode(IntArray(30) { 1 })) else it })
        assertEquals("Sets with answers: 1 of 3", keyCount(one))
        assertEquals("A sheet filled in with the right answers", keyCount(oneSet))
        val keyed = oneSet.copy(keyRows = listOf(AnswerKeyEntity(oneSet.exam.id, NO_SET, KeyCodec.encode(IntArray(30) { 2 }))))
        assertEquals("Its answers take the place of the key's", keyCount(keyed))
    }
}
