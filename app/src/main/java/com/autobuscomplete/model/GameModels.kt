package com.autobuscomplete.model

enum class GamePhase {
    HOME,
    LOBBY,
    WHEEL,
    COUNTDOWN,
    PLAYING,
    REVIEW,
    LEADERBOARD,
    GAME_OVER
}

enum class AnswerStatus {
    EMPTY,
    WRONG_LETTER,
    UNIQUE,
    DUPLICATE,
    REJECTED
}

data class PlayerInfo(
    val id: String,
    val name: String,
    val isHost: Boolean = false,
    val connected: Boolean = true,
    val totalScore: Int = 0,
    val lastRoundScore: Int = 0,
    val filledCount: Int = 0,
    val submitted: Boolean = false
)

data class RoomSettings(
    val totalRounds: Int = 5,
    val roundTimerSeconds: Int = 0, // 0 = no timer
    val allowStopAfterTenSeconds: Boolean = true,
    val categories: List<String> = DEFAULT_CATEGORIES
) {
    companion object {
        val DEFAULT_CATEGORIES = listOf("ولد", "بنت", "جماد", "حيوان", "نبات", "بلاد")
        val SUGGESTED_CATEGORIES = listOf("أكل", "مهنة", "فيلم", "مشهور", "ماركة", "لون")
    }
}

data class AnswerScoreDetail(
    val playerId: String,
    val playerName: String,
    val category: String,
    val rawAnswer: String,
    val normalizedAnswer: String,
    val points: Int,
    val status: AnswerStatus,
    val isRejected: Boolean
)

data class RoundReview(
    val roundNumber: Int,
    val letter: String,
    val stoppedByPlayerName: String,
    val byCategory: Map<String, List<AnswerScoreDetail>>,
    val roundPointsByPlayer: Map<String, Int>
)

data class DiscoveredRoom(
    val roomCode: String,
    val roomName: String,
    val hostName: String,
    val hostIp: String,
    val port: Int,
    val playerCount: Int
)

data class RoomSnapshot(
    val roomCode: String = "",
    val roomName: String = "",
    val hostIp: String = "",
    val port: Int = 45678,
    val phase: GamePhase = GamePhase.HOME,
    val settings: RoomSettings = RoomSettings(),
    val players: List<PlayerInfo> = emptyList(),
    val currentRound: Int = 0,
    val usedLetters: List<String> = emptyList(),
    val currentLetter: String? = null,
    val wheelSpinToken: Int = 0,
    val wheelTargetIndex: Int? = null,
    val countdownSeconds: Int = 3,
    val roundStartedAtEpochMs: Long = 0L,
    val stoppedByPlayerName: String? = null,
    val review: RoundReview? = null
)

data class GameUiState(
    val myPlayerId: String = "",
    val myPlayerName: String = "",
    val isHost: Boolean = false,
    val localIp: String = "192.168.43.1",
    val room: RoomSnapshot = RoomSnapshot(),
    val discoveredRooms: List<DiscoveredRoom> = emptyList(),
    val localAnswers: Map<String, String> = emptyMap(),
    val inputsLocked: Boolean = false,
    val elapsedRoundSeconds: Int = 0,
    val isMuted: Boolean = false,
    val errorMessage: String? = null
)
