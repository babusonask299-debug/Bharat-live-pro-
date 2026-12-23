package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.attemptAutoSignIn
import com.example.auth.signOut
import com.example.data.RoomRepository
import com.example.ui.LobbyViewModel
import com.example.ui.RoomViewModel
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.LobbyScreen
import com.example.ui.screens.RoomScreen
import com.example.ui.theme.BharatLiveProTheme
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private data class ActiveRoomDestination(
    val roomId: String,
    val isVideo: Boolean,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            BharatLiveProTheme {
                AppContent()
            }
        }
    }
}

@Composable
fun AppContent() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var attemptedAutoSignIn by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    LaunchedEffect(Unit) {
        if (!attemptedAutoSignIn && currentUser == null) {
            attemptedAutoSignIn = true
            attemptAutoSignIn(
                context = context,
                credentialManager = credentialManager,
                onAuthSuccess = { currentUser = Firebase.auth.currentUser },
                onUnauthenticated = {},
                scope = scope,
            )
        }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = { currentUser = Firebase.auth.currentUser },
        )
    } else {
        val uid = user.uid
        val displayName = user.displayName?.takeIf { it.isNotBlank() } ?: "User"
        val photoUrl = user.photoUrl?.toString()

        key(uid) {
            var activeRoom by remember { mutableStateOf<ActiveRoomDestination?>(null) }

            Crossfade(targetState = activeRoom, label = "screenTransition") { roomDest ->
                if (roomDest == null) {
                    val lobbyViewModel: LobbyViewModel = viewModel(
                        key = "lobby_$uid",
                        factory = viewModelFactory {
                            initializer {
                                val app = checkNotNull(this[APPLICATION_KEY])
                                val dbId = app.getString(R.string.firestore_database_id)
                                val db = FirebaseFirestore.getInstance(dbId)
                                LobbyViewModel(
                                    repository = RoomRepository(db),
                                    currentUserId = uid,
                                )
                            }
                        },
                    )
                    LobbyScreen(
                        viewModel = lobbyViewModel,
                        userDisplayName = displayName,
                        userPhotoUrl = photoUrl,
                        onOpenRoom = { roomId, isVideo ->
                            activeRoom = ActiveRoomDestination(roomId = roomId, isVideo = isVideo)
                        },
                        onSignOut = {
                            activeRoom = null
                            signOut(
                                credentialManager = credentialManager,
                                scope = scope,
                                onSignOutComplete = { currentUser = null },
                            )
                        },
                    )
                } else {
                    val roomViewModel: RoomViewModel = viewModel(
                        key = "room_${uid}_${roomDest.roomId}",
                        factory = viewModelFactory {
                            initializer {
                                val app = checkNotNull(this[APPLICATION_KEY])
                                val dbId = app.getString(R.string.firestore_database_id)
                                val db = FirebaseFirestore.getInstance(dbId)
                                RoomViewModel(
                                    repository = RoomRepository(db),
                                    roomId = roomDest.roomId,
                                    currentUserId = uid,
                                )
                            }
                        },
                    )
                    RoomScreen(
                        viewModel = roomViewModel,
                        isVideoRoom = roomDest.isVideo,
                        onExit = { activeRoom = null },
                    )
                }
            }
        }
    }
}
