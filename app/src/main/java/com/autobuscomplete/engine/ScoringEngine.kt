package com.autobuscomplete.engine

import com.autobuscomplete.model.AnswerScoreDetail
import com.autobuscomplete.model.AnswerStatus
import com.autobuscomplete.model.PlayerInfo

object ScoringEngine {

    val ARABIC_ALPHABET: List<String> = listOf(
        "أ", "ب", "ت", "ث", "ج", "ح", "خ",
        "د", "ذ", "ر", "ز", "س", "ش", "ص",
        "ض", "ط", "ظ", "ع", "غ", "ف", "ق",
        "ك", "ل", "م", "ن", "هـ", "و", "ي"
    )

    private val DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
    private val ALEF_VARIANTS_REGEX = Regex("[أإآٱ]")
    private val MULTI_SPACE_REGEX = Regex("\\s+")

    /**
     * Normalizes Arabic answers for fair Autobus Complete comparison:
     * - Trims leading/trailing whitespace & collapses inner spaces
     * - Removes Arabic diacritics (tashkeel) and tatweel
     * - Normalizes أ / إ / آ / ٱ -> ا
     * - Normalizes ة -> ه and ى -> ي
     */
    fun normalizeArabic(input: String): String {
        if (input.isBlank()) return ""
        return input
            .trim()
            .replace(DIACRITICS_REGEX, "")
            .replace(ALEF_VARIANTS_REGEX, "ا")
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .replace(MULTI_SPACE_REGEX, " ")
            .lowercase()
    }

    fun normalizeWheelLetter(wheelLetter: String): Char? {
        return normalizeArabic(wheelLetter).firstOrNull()
    }

    fun startsWithLetter(answer: String, wheelLetter: String): Boolean {
        val normAnswer = normalizeArabic(answer)
        val targetChar = normalizeWheelLetter(wheelLetter) ?: return false
        return normAnswer.isNotEmpty() && normAnswer.first() == targetChar
    }

    fun availableLetters(usedLetters: List<String>): List<String> {
        val used = usedLetters.toSet()
        val remaining = ARABIC_ALPHABET.filterNot { it in used }
        return remaining.ifEmpty { ARABIC_ALPHABET }
    }

    fun canTriggerStop(
        categories: List<String>,
        answers: Map<String, String>,
        elapsedSeconds: Int,
        allowStopAfterTenSeconds: Boolean
    ): Boolean {
        val allFilled = categories.isNotEmpty() && categories.all { !answers[it].isNullOrBlank() }
        if (allFilled) return true
        return allowStopAfterTenSeconds && elapsedSeconds >= 10
    }

    fun computeScores(
        players: List<PlayerInfo>,
        categories: List<String>,
        letter: String,
        answersByPlayer: Map<String, Map<String, String>>,
        rejectedKeys: Set<String>
    ): Pair<Map<String, List<AnswerScoreDetail>>, Map<String, Int>> {
        val byCategory = LinkedHashMap<String, List<AnswerScoreDetail>>()
        val roundTotals = players.associate { it.id to 0 }.toMutableMap()

        for (category in categories) {
            val prelim = players.map { player ->
                val raw = answersByPlayer[player.id]?.get(category)?.trim().orEmpty()
                val normalized = normalizeArabic(raw)
                val key = "$category::${player.id}"
                val isRejected = key in rejectedKeys
                val validStart = normalized.isNotEmpty() && startsWithLetter(raw, letter)
                Triple(player, raw to normalized, isRejected to validStart)
            }

            val freq = mutableMapOf<String, Int>()
            for ((_, textPair, flags) in prelim) {
                val (_, normalized) = textPair
                val (isRejected, validStart) = flags
                if (normalized.isNotEmpty() && validStart && !isRejected) {
                    freq[normalized] = (freq[normalized] ?: 0) + 1
                }
            }

            val details = prelim.map { (player, textPair, flags) ->
                val (raw, normalized) = textPair
                val (isRejected, validStart) = flags

                val (status, points) = when {
                    normalized.isEmpty() -> AnswerStatus.EMPTY to 0
                    !validStart -> AnswerStatus.WRONG_LETTER to 0
                    isRejected -> AnswerStatus.REJECTED to 0
                    (freq[normalized] ?: 1) > 1 -> AnswerStatus.DUPLICATE to 5
                    else -> AnswerStatus.UNIQUE to 10
                }

                roundTotals[player.id] = (roundTotals[player.id] ?: 0) + points

                AnswerScoreDetail(
                    playerId = player.id,
                    playerName = player.name,
                    category = category,
                    rawAnswer = raw,
                    normalizedAnswer = normalized,
                    points = points,
                    status = status,
                    isRejected = isRejected
                )
            }

            byCategory[category] = details
        }

        return byCategory to roundTotals
    }
}
