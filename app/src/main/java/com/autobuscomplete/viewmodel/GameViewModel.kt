package com.autobuscomplete.viewmodel

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.autobuscomplete.audio.BuzzerFeedback
import com.autobuscomplete.engine.ScoringEngine
import com.autobuscomplete.model.*
import com.autobuscomplete.network.LanDiscovery
import com.autobuscomplete.network.LocalClient
import com.autobuscomplete.network.LocalServer
import com.autobuscomplete.network.ProtocolJson
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class GameViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val discovery = LanDiscovery(application)
    private val buzzer = BuzzerFeedback(application)

    private val _uiState = MutableStateFlow(
        GameUiState(
            myPlayerId = loadOrCreatePlayerId(),
            myPlayerName = prefs.getString(KEY_PLAYER_NAME, "")?.trim().orEmpty(),
            localIp = discovery.getLocalIpAddress()
        )
    )
    val uiState: StateFlow<GameUiState> = _uiState.asStateFlow()

    private fun loadOrCreatePlayerId(): String {
        val existing = prefs.getString(KEY_PLAYER_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val generated = UUID.randomUUID().toString().take(8)
        prefs.edit().putString(KEY_PLAYER_ID, generated).apply()
        return generated
    }

    fun updatePlayerName(name: String) {
        val bounded = name.take(24)
        _uiState.update { it.copy(myPlayerName = bounded) }
        prefs.edit().putString(KEY_PLAYER_NAME, bounded.trim()).apply()
    }

    private var localServer: LocalServer? = null
    private var localClient: LocalClient? = null

    private val hostAnswersByPlayer = ConcurrentHashMap<String, Map<String, String>>()
    private val hostRejectedKeys = ConcurrentHashMap.newKeySet<String>()
    private var hostWheelJob: Job? = null
    private var hostCountdownJob: Job? = null
    private var hostRoundTimerJob: Job? = null
    private var hostSubmitGraceJob: Job? = null
    private var elapsedTickerJob: Job? = null

    init {
        startRoomDiscovery()
    }

    fun startRoomDiscovery() {
        _uiState.update { it.copy(localIp = discovery.getLocalIpAddress()) }
        discovery.startClientDiscovery { rooms ->
            _uiState.update { it.copy(discoveredRooms = rooms) }
        }
    }

    fun toggleMute() {
        val next = !_uiState.value.isMuted
        buzzer.isMuted = next
        _uiState.update { it.copy(isMuted = next) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    // =========================================================================
    // HOST FLOW ("إنشاء غرفة")
    // =========================================================================

    fun createRoom(playerName: String, customRoomName: String) {
        val cleanName = playerName.trim().take(24)
        if (cleanName.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "يرجى إدخال اسم اللاعب أولاً") }
            return
        }
        prefs.edit().putString(KEY_PLAYER_NAME, cleanName).apply()

        leaveRoom()
        discovery.stopClientDiscovery()

        val roomCode = (1000..9999).random().toString()
        val roomName = customRoomName.trim().take(32).ifEmpty { "طاولة $cleanName" }
        val localIp = discovery.getLocalIpAddress()
        val hostId = _uiState.value.myPlayerId

        val server = LocalServer(
            port = LocalServer.DEFAULT_TCP_PORT,
            onMessageReceived = { clientId, json -> handleClientPacketOnHost(clientId, json) },
            onClientDisconnected = { clientId -> handleClientDisconnectedOnHost(clientId) }
        )

        val actualPort = runCatching { server.start() }.getOrElse {
            _uiState.update { it.copy(errorMessage = "تعذر تشغيل الخادم المحلي على الجهاز") }
            startRoomDiscovery()
            return
        }
        localServer = server

        val hostPlayer = PlayerInfo(id = hostId, name = cleanName, isHost = true, connected = true)
        val initialSnapshot = RoomSnapshot(
            roomCode = roomCode,
            roomName = roomName,
            hostIp = localIp,
            port = actualPort,
            phase = GamePhase.LOBBY,
            settings = RoomSettings(),
            players = listOf(hostPlayer)
        )

        _uiState.update {
            it.copy(
                myPlayerName = cleanName,
                isHost = true,
                localIp = localIp,
                room = initialSnapshot,
                localAnswers = emptyMap(),
                inputsLocked = false,
                errorMessage = null
            )
        }

        discovery.startHostBeacon(
            roomCodeProvider = { _uiState.value.room.roomCode },
            roomNameProvider = { _uiState.value.room.roomName },
            hostNameProvider = { cleanName },
            playerCountProvider = { _uiState.value.room.players.count { p -> p.connected } },
            tcpPort = actualPort
        )
    }

    // =========================================================================
    // CLIENT FLOW ("انضمام لغرفة")
    // =========================================================================

    fun joinRoom(
        playerName: String,
        hostIp: String,
        roomCode: String,
        port: Int = LocalServer.DEFAULT_TCP_PORT
    ) {
        val cleanName = playerName.trim().take(24)
        val cleanIp = hostIp.trim()
        if (cleanName.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "يرجى إدخال اسم اللاعب أولاً") }
            return
        }
        prefs.edit().putString(KEY_PLAYER_NAME, cleanName).apply()
        if (cleanIp.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "يرجى إدخال عنوان IP الخاص بالمضيف") }
            return
        }

        leaveRoom()
        discovery.stopClientDiscovery()

        val myId = _uiState.value.myPlayerId
        val client = LocalClient(
            onMessage = { json -> handleHostPacketOnClient(json) },
            onDisconnected = { reason ->
                stopElapsedTicker()
                _uiState.update {
                    it.copy(
                        room = RoomSnapshot(phase = GamePhase.HOME),
                        isHost = false,
                        errorMessage = reason
                    )
                }
                startRoomDiscovery()
            }
        )
        localClient = client

        client.connect(
            hostIp = cleanIp,
            port = port,
            onConnected = {
                _uiState.update {
                    it.copy(myPlayerName = cleanName, isHost = false, errorMessage = null)
                }
                client.send(ProtocolJson.encodeJoin(myId, cleanName, roomCode.trim()))
            },
            onFailed = { err ->
                _uiState.update { it.copy(errorMessage = err) }
                startRoomDiscovery()
            }
        )
    }

    fun leaveRoom() {
        cancelHostTimers()
        stopElapsedTicker()
        discovery.stopHostBeacon()
        localServer?.stop()
        localServer = null
        localClient?.disconnect()
        localClient = null
        hostAnswersByPlayer.clear()
        hostRejectedKeys.clear()
        _uiState.update {
            it.copy(
                isHost = false,
                room = RoomSnapshot(phase = GamePhase.HOME),
                localAnswers = emptyMap(),
                inputsLocked = false,
                elapsedRoundSeconds = 0
            )
        }
        startRoomDiscovery()
    }

    // =========================================================================
    // LOBBY & GAMEPLAY ACTIONS
    // =========================================================================

    fun updateSettings(transform: (RoomSettings) -> RoomSettings) {
        if (!_uiState.value.isHost) return
        updateHostRoom { it.copy(settings = transform(it.settings)) }
    }

    fun startGame() {
        if (!_uiState.value.isHost) return
        cancelHostTimers()
        updateHostRoom { room ->
            room.copy(
                phase = GamePhase.WHEEL,
                currentRound = 1,
                usedLetters = emptyList(),
                currentLetter = null,
                wheelTargetIndex = null,
                review = null,
                stoppedByPlayerName = null,
                players = room.players.map {
                    it.copy(totalScore = 0, lastRoundScore = 0, filledCount = 0, submitted = false)
                }
            )
        }
    }

    fun spinWheel() {
        if (!_uiState.value.isHost || _uiState.value.room.phase != GamePhase.WHEEL) return
        if (hostWheelJob?.isActive == true) return

        val room = _uiState.value.room
        val available = ScoringEngine.availableLetters(room.usedLetters)
        val chosen = available.random()
        val targetIndex = ScoringEngine.ARABIC_ALPHABET.indexOf(chosen)

        updateHostRoom {
            it.copy(
                currentLetter = chosen,
                wheelTargetIndex = targetIndex,
                wheelSpinToken = it.wheelSpinToken + 1
            )
        }

        hostWheelJob = viewModelScope.launch {
            val tickDelays = listOf(120L, 140L, 160L, 200L, 240L, 300L, 380L, 460L, 560L)
            for (d in tickDelays) {
                delay(d)
                buzzer.playWheelTick()
            }
            delay(1240)
            updateHostRoom {
                it.copy(usedLetters = (it.usedLetters + chosen).distinct())
            }
            startHostCountdown()
        }
    }

    fun onAnswerChanged(category: String, value: String) {
        if (_uiState.value.inputsLocked || _uiState.value.room.phase != GamePhase.PLAYING) return
        val updated = _uiState.value.localAnswers.toMutableMap().apply {
            put(category, value.take(60))
        }
        _uiState.update { it.copy(localAnswers = updated) }

        val myId = _uiState.value.myPlayerId
        if (_uiState.value.isHost) {
            recordDraftOnHost(myId, updated)
        } else {
            localClient?.send(ProtocolJson.encodeDraft(myId, updated))
        }
    }

    fun triggerStop() {
        if (_uiState.value.inputsLocked || _uiState.value.room.phase != GamePhase.PLAYING) return
        val myId = _uiState.value.myPlayerId
        val answers = _uiState.value.localAnswers
        _uiState.update { it.copy(inputsLocked = true) }

        if (_uiState.value.isHost) {
            handleStopOnHost(myId, answers)
        } else {
            localClient?.send(ProtocolJson.encodeStop(myId, answers))
        }
    }

    fun toggleDispute(category: String, targetPlayerId: String) {
        val myId = _uiState.value.myPlayerId
        if (_uiState.value.isHost) {
            toggleDisputeOnHost(category, targetPlayerId)
        } else {
            localClient?.send(ProtocolJson.encodeToggleDispute(myId, category, targetPlayerId))
        }
    }

    fun finalizeReview() {
        if (!_uiState.value.isHost) return
        val review = _uiState.value.room.review ?: return
        updateHostRoom { room ->
            val updatedPlayers = room.players.map { p ->
                val gained = review.roundPointsByPlayer[p.id] ?: 0
                p.copy(lastRoundScore = gained, totalScore = p.totalScore + gained)
            }
            val nextPhase = if (room.currentRound >= room.settings.totalRounds) {
                GamePhase.GAME_OVER
            } else {
                GamePhase.LEADERBOARD
            }
            room.copy(phase = nextPhase, players = updatedPlayers)
        }
    }

    fun nextRound() {
        if (!_uiState.value.isHost) return
        updateHostRoom { room ->
            room.copy(
                phase = GamePhase.WHEEL,
                currentRound = room.currentRound + 1,
                currentLetter = null,
                wheelTargetIndex = null,
                review = null,
                stoppedByPlayerName = null,
                players = room.players.map { it.copy(filledCount = 0, submitted = false) }
            )
        }
    }

    fun resetToLobby() {
        if (!_uiState.value.isHost) return
        cancelHostTimers()
        hostAnswersByPlayer.clear()
        hostRejectedKeys.clear()
        updateHostRoom { room ->
            room.copy(
                phase = GamePhase.LOBBY,
                currentRound = 0,
                usedLetters = emptyList(),
                currentLetter = null,
                wheelTargetIndex = null,
                review = null,
                stoppedByPlayerName = null,
                players = room.players.map {
                    it.copy(totalScore = 0, lastRoundScore = 0, filledCount = 0, submitted = false)
                }
            )
        }
    }

    // =========================================================================
    // HOST INTERNAL STATE MACHINE
    // =========================================================================

    private fun handleClientPacketOnHost(clientId: String, json: JSONObject) {
        when (json.optString("type")) {
            "JOIN" -> {
                val name = json.optString("playerName").trim().take(24)
                val requestedCode = json.optString("roomCode").trim()
                val currentCode = _uiState.value.room.roomCode
                if (requestedCode.isNotEmpty() && requestedCode != currentCode) {
                    localServer?.sendTo(clientId, ProtocolJson.encodeError("كود الغرفة غير صحيح"))
                    return
                }
                updateHostRoom { room ->
                    val existing = room.players.indexOfFirst { it.id == clientId }
                    val updatedList = if (existing >= 0) {
                        room.players.toMutableList().apply {
                            this[existing] = this[existing].copy(name = name, connected = true)
                        }
                    } else {
                        room.players + PlayerInfo(
                            id = clientId,
                            name = name,
                            isHost = false,
                            connected = true
                        )
                    }
                    room.copy(players = updatedList)
                }
            }
            "DRAFT" -> {
                val answers = ProtocolJson.decodeAnswersMap(json.getJSONObject("answers"))
                recordDraftOnHost(clientId, answers)
            }
            "STOP" -> {
                val answers = ProtocolJson.decodeAnswersMap(json.getJSONObject("answers"))
                handleStopOnHost(clientId, answers)
            }
            "SUBMIT" -> {
                val answers = ProtocolJson.decodeAnswersMap(json.getJSONObject("answers"))
                hostAnswersByPlayer[clientId] = answers
                updateHostRoom { room ->
                    room.copy(players = room.players.map {
                        if (it.id == clientId) it.copy(submitted = true) else it
                    })
                }
                if (_uiState.value.room.phase == GamePhase.REVIEW) {
                    recomputeHostReview()
                }
            }
            "TOGGLE_DISPUTE" -> {
                toggleDisputeOnHost(json.optString("category"), json.optString("targetPlayerId"))
            }
        }
    }

    private fun handleClientDisconnectedOnHost(clientId: String) {
        updateHostRoom { room ->
            if (room.phase == GamePhase.LOBBY) {
                room.copy(players = room.players.filterNot { it.id == clientId })
            } else {
                room.copy(players = room.players.map {
                    if (it.id == clientId) it.copy(connected = false) else it
                })
            }
        }
    }

    private fun startHostCountdown() {
        hostCountdownJob?.cancel()
        hostCountdownJob = viewModelScope.launch {
            for (sec in 3 downTo 1) {
                buzzer.playCountdownTick(isFinalGo = false)
                updateHostRoom { it.copy(phase = GamePhase.COUNTDOWN, countdownSeconds = sec) }
                delay(950)
            }
            buzzer.playCountdownTick(isFinalGo = true)
            startHostPlayingPhase()
        }
    }

    private fun startHostPlayingPhase() {
        hostAnswersByPlayer.clear()
        hostRejectedKeys.clear()
        _uiState.update {
            it.copy(localAnswers = emptyMap(), inputsLocked = false, elapsedRoundSeconds = 0)
        }
        val now = System.currentTimeMillis()
        updateHostRoom { room ->
            room.copy(
                phase = GamePhase.PLAYING,
                roundStartedAtEpochMs = now,
                stoppedByPlayerName = null,
                review = null,
                players = room.players.map { it.copy(filledCount = 0, submitted = false) }
            )
        }
        startElapsedTicker(now)

        val timerSec = _uiState.value.room.settings.roundTimerSeconds
        if (timerSec > 0) {
            hostRoundTimerJob?.cancel()
            hostRoundTimerJob = viewModelScope.launch {
                delay(timerSec * 1000L)
                lockRoundOnHost("انتهى الوقت")
            }
        }
    }

    private fun recordDraftOnHost(playerId: String, answers: Map<String, String>) {
        hostAnswersByPlayer[playerId] = answers
        val filled = _uiState.value.room.settings.categories.count { !answers[it].isNullOrBlank() }
        updateHostRoom { room ->
            room.copy(players = room.players.map {
                if (it.id == playerId) it.copy(filledCount = filled) else it
            })
        }
    }

    private fun handleStopOnHost(stopperId: String, stopperAnswers: Map<String, String>) {
        if (_uiState.value.room.phase != GamePhase.PLAYING) return
        hostAnswersByPlayer[stopperId] = stopperAnswers
        val stopperName = _uiState.value.room.players.find { it.id == stopperId }?.name ?: "لاعب"
        lockRoundOnHost(stopperName)
    }

    private fun lockRoundOnHost(stoppedByName: String) {
        if (_uiState.value.room.phase != GamePhase.PLAYING) return
        hostRoundTimerJob?.cancel()
        stopElapsedTicker()
        buzzer.playStopBuzzer()

        hostAnswersByPlayer[_uiState.value.myPlayerId] = _uiState.value.localAnswers
        _uiState.update { it.copy(inputsLocked = true) }

        localServer?.broadcast(ProtocolJson.encodeRoundLocked(stoppedByName))

        hostSubmitGraceJob?.cancel()
        hostSubmitGraceJob = viewModelScope.launch {
            delay(500)
            enterHostReviewPhase(stoppedByName)
        }
    }

    private fun enterHostReviewPhase(stoppedByName: String) {
        val room = _uiState.value.room
        val letter = room.currentLetter ?: "أ"
        val (byCategory, totals) = ScoringEngine.computeScores(
            players = room.players,
            categories = room.settings.categories,
            letter = letter,
            answersByPlayer = hostAnswersByPlayer,
            rejectedKeys = hostRejectedKeys
        )
        updateHostRoom {
            it.copy(
                phase = GamePhase.REVIEW,
                stoppedByPlayerName = stoppedByName,
                review = RoundReview(
                    roundNumber = it.currentRound,
                    letter = letter,
                    stoppedByPlayerName = stoppedByName,
                    byCategory = byCategory,
                    roundPointsByPlayer = totals
                )
            )
        }
    }

    private fun toggleDisputeOnHost(category: String, targetPlayerId: String) {
        if (_uiState.value.room.phase != GamePhase.REVIEW) return
        val key = "$category::$targetPlayerId"
        if (!hostRejectedKeys.remove(key)) {
            hostRejectedKeys.add(key)
        }
        recomputeHostReview()
    }

    private fun recomputeHostReview() {
        val room = _uiState.value.room
        val currentRev = room.review ?: return
        val (byCategory, totals) = ScoringEngine.computeScores(
            players = room.players,
            categories = room.settings.categories,
            letter = currentRev.letter,
            answersByPlayer = hostAnswersByPlayer,
            rejectedKeys = hostRejectedKeys
        )
        updateHostRoom {
            it.copy(
                review = currentRev.copy(
                    byCategory = byCategory,
                    roundPointsByPlayer = totals
                )
            )
        }
    }

    private fun updateHostRoom(transform: (RoomSnapshot) -> RoomSnapshot) {
        val next = transform(_uiState.value.room)
        _uiState.update { it.copy(room = next) }
        localServer?.broadcast(ProtocolJson.encodeSnapshot(next))
    }

    // =========================================================================
    // CLIENT PACKET RECEIVER
    // =========================================================================

    private fun handleHostPacketOnClient(json: JSONObject) {
        when (json.optString("type")) {
            "SNAPSHOT" -> {
                val prevPhase = _uiState.value.room.phase
                val nextRoom = ProtocolJson.decodeSnapshot(json)
                if (nextRoom.phase == GamePhase.COUNTDOWN && prevPhase != GamePhase.COUNTDOWN) {
                    buzzer.playCountdownTick(false)
                } else if (nextRoom.phase == GamePhase.PLAYING && prevPhase != GamePhase.PLAYING) {
                    buzzer.playCountdownTick(true)
                    _uiState.update { it.copy(localAnswers = emptyMap(), inputsLocked = false) }
                    startElapsedTicker(System.currentTimeMillis())
                } else if (nextRoom.phase != GamePhase.PLAYING) {
                    stopElapsedTicker()
                }
                _uiState.update { it.copy(room = nextRoom) }
            }
            "ROUND_LOCKED" -> {
                buzzer.playStopBuzzer()
                stopElapsedTicker()
                val snapshotAnswers = _uiState.value.localAnswers
                val myId = _uiState.value.myPlayerId
                _uiState.update { it.copy(inputsLocked = true) }
                localClient?.send(ProtocolJson.encodeSubmit(myId, snapshotAnswers))
            }
            "ERROR" -> {
                _uiState.update { it.copy(errorMessage = json.optString("message")) }
            }
        }
    }

    private fun startElapsedTicker(startedAtMs: Long) {
        elapsedTickerJob?.cancel()
        elapsedTickerJob = viewModelScope.launch {
            while (isActive) {
                val sec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
                _uiState.update { it.copy(elapsedRoundSeconds = sec) }
                delay(500)
            }
        }
    }

    private fun stopElapsedTicker() {
        elapsedTickerJob?.cancel()
        elapsedTickerJob = null
    }

    private fun cancelHostTimers() {
        hostWheelJob?.cancel()
        hostCountdownJob?.cancel()
        hostRoundTimerJob?.cancel()
        hostSubmitGraceJob?.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        leaveRoom()
        discovery.stopClientDiscovery()
        buzzer.release()
    }

    companion object {
        private const val PREFS_NAME = "autobus_complete_prefs"
        private const val KEY_PLAYER_NAME = "saved_player_name"
        private const val KEY_PLAYER_ID = "saved_player_id"
    }
}
