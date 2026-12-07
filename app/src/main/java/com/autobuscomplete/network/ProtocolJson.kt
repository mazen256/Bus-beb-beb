package com.autobuscomplete.network

import com.autobuscomplete.model.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dependency-free JSON protocol serializer built on Android's org.json.
 * Every TCP message is transmitted as a single UTF-8 JSON line terminated by '\n'.
 */
object ProtocolJson {

    fun encodeJoin(playerId: String, playerName: String, roomCode: String): String =
        JSONObject().apply {
            put("type", "JOIN")
            put("playerId", playerId)
            put("playerName", playerName)
            put("roomCode", roomCode)
        }.toString()

    fun encodeDraft(playerId: String, answers: Map<String, String>): String =
        JSONObject().apply {
            put("type", "DRAFT")
            put("playerId", playerId)
            put("answers", JSONObject(answers))
        }.toString()

    fun encodeStop(playerId: String, answers: Map<String, String>): String =
        JSONObject().apply {
            put("type", "STOP")
            put("playerId", playerId)
            put("answers", JSONObject(answers))
        }.toString()

    fun encodeSubmit(playerId: String, answers: Map<String, String>): String =
        JSONObject().apply {
            put("type", "SUBMIT")
            put("playerId", playerId)
            put("answers", JSONObject(answers))
        }.toString()

    fun encodeToggleDispute(playerId: String, category: String, targetPlayerId: String): String =
        JSONObject().apply {
            put("type", "TOGGLE_DISPUTE")
            put("playerId", playerId)
            put("category", category)
            put("targetPlayerId", targetPlayerId)
        }.toString()

    fun encodeRoundLocked(stoppedBy: String): String =
        JSONObject().apply {
            put("type", "ROUND_LOCKED")
            put("stoppedBy", stoppedBy)
        }.toString()

    fun encodeError(message: String): String =
        JSONObject().apply {
            put("type", "ERROR")
            put("message", message)
        }.toString()

    fun encodeSnapshot(snapshot: RoomSnapshot): String =
        JSONObject().apply {
            put("type", "SNAPSHOT")
            put("roomCode", snapshot.roomCode)
            put("roomName", snapshot.roomName)
            put("hostIp", snapshot.hostIp)
            put("port", snapshot.port)
            put("phase", snapshot.phase.name)
            put("currentRound", snapshot.currentRound)
            put("usedLetters", JSONArray(snapshot.usedLetters))
            put("currentLetter", snapshot.currentLetter ?: JSONObject.NULL)
            put("wheelSpinToken", snapshot.wheelSpinToken)
            put("wheelTargetIndex", snapshot.wheelTargetIndex ?: JSONObject.NULL)
            put("countdownSeconds", snapshot.countdownSeconds)
            put("roundStartedAtEpochMs", snapshot.roundStartedAtEpochMs)
            put("stoppedByPlayerName", snapshot.stoppedByPlayerName ?: JSONObject.NULL)

            put("settings", JSONObject().apply {
                put("totalRounds", snapshot.settings.totalRounds)
                put("roundTimerSeconds", snapshot.settings.roundTimerSeconds)
                put("allowStopAfterTenSeconds", snapshot.settings.allowStopAfterTenSeconds)
                put("categories", JSONArray(snapshot.settings.categories))
            })

            put("players", JSONArray().apply {
                snapshot.players.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("isHost", p.isHost)
                        put("connected", p.connected)
                        put("totalScore", p.totalScore)
                        put("lastRoundScore", p.lastRoundScore)
                        put("filledCount", p.filledCount)
                        put("submitted", p.submitted)
                    })
                }
            })

            snapshot.review?.let { rev ->
                put("review", JSONObject().apply {
                    put("roundNumber", rev.roundNumber)
                    put("letter", rev.letter)
                    put("stoppedByPlayerName", rev.stoppedByPlayerName)
                    put("roundPointsByPlayer", JSONObject(rev.roundPointsByPlayer))
                    put("byCategory", JSONObject().apply {
                        rev.byCategory.forEach { (cat, details) ->
                            put(cat, JSONArray().apply {
                                details.forEach { d ->
                                    put(JSONObject().apply {
                                        put("playerId", d.playerId)
                                        put("playerName", d.playerName)
                                        put("category", d.category)
                                        put("rawAnswer", d.rawAnswer)
                                        put("normalizedAnswer", d.normalizedAnswer)
                                        put("points", d.points)
                                        put("status", d.status.name)
                                        put("isRejected", d.isRejected)
                                    })
                                }
                            })
                        }
                    })
                })
            }
        }.toString()

    fun decodeSnapshot(json: JSONObject): RoomSnapshot {
        val settingsObj = json.getJSONObject("settings")
        val categoriesArr = settingsObj.getJSONArray("categories")
        val categories = List(categoriesArr.length()) { categoriesArr.getString(it) }

        val usedArr = json.getJSONArray("usedLetters")
        val usedLetters = List(usedArr.length()) { usedArr.getString(it) }

        val playersArr = json.getJSONArray("players")
        val players = List(playersArr.length()) { idx ->
            val p = playersArr.getJSONObject(idx)
            PlayerInfo(
                id = p.getString("id"),
                name = p.getString("name"),
                isHost = p.optBoolean("isHost", false),
                connected = p.optBoolean("connected", true),
                totalScore = p.optInt("totalScore", 0),
                lastRoundScore = p.optInt("lastRoundScore", 0),
                filledCount = p.optInt("filledCount", 0),
                submitted = p.optBoolean("submitted", false)
            )
        }

        val review = if (json.has("review") && !json.isNull("review")) {
            val r = json.getJSONObject("review")
            val ptsObj = r.getJSONObject("roundPointsByPlayer")
            val ptsMap = mutableMapOf<String, Int>()
            ptsObj.keys().forEach { k -> ptsMap[k] = ptsObj.getInt(k) }

            val catObj = r.getJSONObject("byCategory")
            val byCategory = LinkedHashMap<String, List<AnswerScoreDetail>>()
            catObj.keys().forEach { cat ->
                val arr = catObj.getJSONArray(cat)
                byCategory[cat] = List(arr.length()) { i ->
                    val d = arr.getJSONObject(i)
                    AnswerScoreDetail(
                        playerId = d.getString("playerId"),
                        playerName = d.getString("playerName"),
                        category = d.getString("category"),
                        rawAnswer = d.optString("rawAnswer", ""),
                        normalizedAnswer = d.optString("normalizedAnswer", ""),
                        points = d.optInt("points", 0),
                        status = runCatching { AnswerStatus.valueOf(d.getString("status")) }
                            .getOrDefault(AnswerStatus.EMPTY),
                        isRejected = d.optBoolean("isRejected", false)
                    )
                }
            }

            RoundReview(
                roundNumber = r.getInt("roundNumber"),
                letter = r.getString("letter"),
                stoppedByPlayerName = r.optString("stoppedByPlayerName", ""),
                byCategory = byCategory,
                roundPointsByPlayer = ptsMap
            )
        } else {
            null
        }

        return RoomSnapshot(
            roomCode = json.optString("roomCode", ""),
            roomName = json.optString("roomName", ""),
            hostIp = json.optString("hostIp", ""),
            port = json.optInt("port", 45678),
            phase = runCatching { GamePhase.valueOf(json.getString("phase")) }
                .getOrDefault(GamePhase.LOBBY),
            settings = RoomSettings(
                totalRounds = settingsObj.optInt("totalRounds", 5),
                roundTimerSeconds = settingsObj.optInt("roundTimerSeconds", 0),
                allowStopAfterTenSeconds = settingsObj.optBoolean("allowStopAfterTenSeconds", true),
                categories = categories
            ),
            players = players,
            currentRound = json.optInt("currentRound", 0),
            usedLetters = usedLetters,
            currentLetter = if (json.isNull("currentLetter")) null else json.optString("currentLetter"),
            wheelSpinToken = json.optInt("wheelSpinToken", 0),
            wheelTargetIndex = if (json.isNull("wheelTargetIndex")) null else json.optInt("wheelTargetIndex"),
            countdownSeconds = json.optInt("countdownSeconds", 3),
            roundStartedAtEpochMs = json.optLong("roundStartedAtEpochMs", 0L),
            stoppedByPlayerName = if (json.isNull("stoppedByPlayerName")) null else json.optString("stoppedByPlayerName"),
            review = review
        )
    }

    fun decodeAnswersMap(obj: JSONObject): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        obj.keys().forEach { key ->
            map[key] = obj.optString(key, "")
        }
        return map
    }
}
