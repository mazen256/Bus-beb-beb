package com.autobuscomplete.engine

import com.autobuscomplete.model.AnswerStatus
import com.autobuscomplete.model.PlayerInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoringEngineTest {

    @Test
    fun alphabetHasAll28UniqueArabicLetters() {
        assertEquals(28, ScoringEngine.ARABIC_ALPHABET.size)
        assertEquals(28, ScoringEngine.ARABIC_ALPHABET.toSet().size)
    }

    @Test
    fun normalizeArabicHandlesAlefTehMarbutaTashkeelAndSpaces() {
        assertEquals("احمد", ScoringEngine.normalizeArabic("  أَحْمَد  "))
        assertEquals("ابراهيم", ScoringEngine.normalizeArabic("إبراهيم"))
        assertEquals("ادم", ScoringEngine.normalizeArabic("آدم"))
        assertEquals("مدرسه", ScoringEngine.normalizeArabic("مدرسة"))
        assertEquals("مدرسه", ScoringEngine.normalizeArabic("مدرسه"))
        assertEquals("مستشفي", ScoringEngine.normalizeArabic("مستشفى"))
        assertEquals("شجره خضراء", ScoringEngine.normalizeArabic("  شجرة   خضراء "))
    }

    @Test
    fun startsWithLetterMatchesNormalizedAlefAndHa() {
        assertTrue(ScoringEngine.startsWithLetter("احمد", "أ"))
        assertTrue(ScoringEngine.startsWithLetter("إسلام", "أ"))
        assertTrue(ScoringEngine.startsWithLetter("آية", "أ"))
        assertFalse(ScoringEngine.startsWithLetter("كريم", "أ"))
        assertTrue(ScoringEngine.startsWithLetter("هند", "هـ"))
        assertFalse(ScoringEngine.startsWithLetter("   ", "هـ"))
    }

    @Test
    fun computeScoresAwardsUnique10Duplicate5AndInvalid0() {
        val players = listOf(
            PlayerInfo(id = "p1", name = "أحمد", isHost = true),
            PlayerInfo(id = "p2", name = "سارة"),
            PlayerInfo(id = "p3", name = "كريم")
        )
        val categories = listOf("ولد", "جماد", "حيوان")
        val answers = mapOf(
            "p1" to mapOf("ولد" to "أحمد", "جماد" to "إبرة", "حيوان" to "أسد"),
            "p2" to mapOf("ولد" to "احمد ", "جماد" to "ابره", "حيوان" to "أرنب"),
            "p3" to mapOf("ولد" to "آدم", "جماد" to "كرسي", "حيوان" to "")
        )

        val (byCat, totals) = ScoringEngine.computeScores(
            players = players,
            categories = categories,
            letter = "أ",
            answersByPlayer = answers,
            rejectedKeys = emptySet()
        )

        assertEquals(5, byCat["ولد"]!![0].points)
        assertEquals(AnswerStatus.DUPLICATE, byCat["ولد"]!![0].status)
        assertEquals(5, byCat["ولد"]!![1].points)
        assertEquals(10, byCat["ولد"]!![2].points)

        assertEquals(5, byCat["جماد"]!![0].points)
        assertEquals(5, byCat["جماد"]!![1].points)
        assertEquals(0, byCat["جماد"]!![2].points)
        assertEquals(AnswerStatus.WRONG_LETTER, byCat["جماد"]!![2].status)

        assertEquals(10, byCat["حيوان"]!![0].points)
        assertEquals(10, byCat["حيوان"]!![1].points)
        assertEquals(0, byCat["حيوان"]!![2].points)
        assertEquals(AnswerStatus.EMPTY, byCat["حيوان"]!![2].status)

        assertEquals(20, totals["p1"])
        assertEquals(20, totals["p2"])
        assertEquals(10, totals["p3"])
    }

    @Test
    fun rejectingOneDuplicateUpgradesRemainingAnswerTo10() {
        val players = listOf(
            PlayerInfo(id = "p1", name = "علي"),
            PlayerInfo(id = "p2", name = "منى")
        )
        val answers = mapOf(
            "p1" to mapOf("حيوان" to "أسد"),
            "p2" to mapOf("حيوان" to "اسد")
        )

        val (byCat, totals) = ScoringEngine.computeScores(
            players = players,
            categories = listOf("حيوان"),
            letter = "أ",
            answersByPlayer = answers,
            rejectedKeys = setOf("حيوان::p2")
        )

        assertEquals(AnswerStatus.UNIQUE, byCat["حيوان"]!![0].status)
        assertEquals(10, totals["p1"])
        assertEquals(AnswerStatus.REJECTED, byCat["حيوان"]!![1].status)
        assertEquals(0, totals["p2"])
    }

    @Test
    fun stopRuleUnlocksWhenAllFilledOrAfterTenSeconds() {
        val cats = listOf("ولد", "بنت")
        assertFalse(ScoringEngine.canTriggerStop(cats, mapOf("ولد" to "أحمد"), 5, true))
        assertTrue(ScoringEngine.canTriggerStop(cats, mapOf("ولد" to "أحمد", "بنت" to "أمل"), 2, false))
        assertTrue(ScoringEngine.canTriggerStop(cats, emptyMap(), 10, true))
        assertFalse(ScoringEngine.canTriggerStop(cats, emptyMap(), 15, false))
    }
}
