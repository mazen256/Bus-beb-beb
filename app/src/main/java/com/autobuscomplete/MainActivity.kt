package com.autobuscomplete

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.autobuscomplete.model.GamePhase
import com.autobuscomplete.ui.screens.*
import com.autobuscomplete.ui.theme.AutobusCompleteTheme
import com.autobuscomplete.ui.theme.CafeCanvas
import com.autobuscomplete.viewmodel.GameViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#12100E")),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.parseColor("#12100E"))
        )

        setContent {
            AutobusCompleteTheme {
                val vm: GameViewModel = viewModel()
                val state by vm.uiState.collectAsState()

                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeDrawingPadding(),
                    color = CafeCanvas
                ) {
                    when (state.room.phase) {
                        GamePhase.HOME -> HomeScreen(
                            playerName = state.myPlayerName,
                            onPlayerNameChanged = vm::updatePlayerName,
                            localIp = state.localIp,
                            discoveredRooms = state.discoveredRooms,
                            isMuted = state.isMuted,
                            errorMessage = state.errorMessage,
                            onCreateRoom = vm::createRoom,
                            onJoinRoom = vm::joinRoom,
                            onRefreshDiscovery = vm::startRoomDiscovery,
                            onToggleMute = vm::toggleMute,
                            onDismissError = vm::clearError
                        )
                        GamePhase.LOBBY -> LobbyScreen(
                            room = state.room,
                            myPlayerId = state.myPlayerId,
                            isHost = state.isHost,
                            onUpdateSettings = vm::updateSettings,
                            onStartGame = vm::startGame,
                            onLeaveRoom = vm::leaveRoom
                        )
                        GamePhase.WHEEL, GamePhase.COUNTDOWN -> WheelAndCountdownScreen(
                            room = state.room,
                            isHost = state.isHost,
                            onSpinWheel = vm::spinWheel
                        )
                        GamePhase.PLAYING -> ActiveRoundScreen(
                            room = state.room,
                            myPlayerId = state.myPlayerId,
                            localAnswers = state.localAnswers,
                            inputsLocked = state.inputsLocked,
                            elapsedSeconds = state.elapsedRoundSeconds,
                            onAnswerChanged = vm::onAnswerChanged,
                            onTriggerStop = vm::triggerStop
                        )
                        GamePhase.REVIEW -> ReviewVotingScreen(
                            room = state.room,
                            isHost = state.isHost,
                            onToggleDispute = vm::toggleDispute,
                            onFinalizeReview = vm::finalizeReview
                        )
                        GamePhase.LEADERBOARD, GamePhase.GAME_OVER -> LeaderboardScreen(
                            room = state.room,
                            myPlayerId = state.myPlayerId,
                            isHost = state.isHost,
                            onNextRound = vm::nextRound,
                            onResetToLobby = vm::resetToLobby
                        )
                    }
                }
            }
        }
    }
}
