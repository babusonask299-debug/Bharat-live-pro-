package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.Room
import com.example.data.Seat
import com.example.data.UiState
import com.example.rtc.AgoraEngineManager
import com.example.ui.RoomViewModel
import com.example.ui.theme.AmberGold
import com.example.ui.theme.MagentaGlow
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceCardElevated
import com.example.ui.theme.TealLive
import kotlinx.coroutines.delay

@Composable
fun RoomScreen(
    viewModel: RoomViewModel,
    isVideoRoom: Boolean,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val roomState by viewModel.roomState.collectAsStateWithLifecycle()
    val seatsByIndex by viewModel.seatsState.collectAsStateWithLifecycle()
    val isMuted by viewModel.isMuted.collectAsStateWithLifecycle()
    val actionError by viewModel.actionError.collectAsStateWithLifecycle()

    val agoraManager = remember(context) { AgoraEngineManager(context) }
    val agoraStatus by agoraManager.status.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showCloseDialog by remember { mutableStateOf(false) }
    var wasOnSeat by remember { mutableStateOf(false) }
    var likePulse by remember { mutableStateOf(false) }

    val requiredPermissions = remember(isVideoRoom) {
        if (isVideoRoom) {
            arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        } else {
            arrayOf(Manifest.permission.RECORD_AUDIO)
        }
    }

    var permissionsGranted by remember {
        mutableStateOf(
            requiredPermissions.all { perm ->
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            }
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        permissionsGranted = requiredPermissions.all { grants[it] == true }
    }

    LaunchedEffect(Unit) {
        if (!permissionsGranted) {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    LaunchedEffect(permissionsGranted, viewModel.roomId) {
        if (permissionsGranted) {
            agoraManager.initializeAndJoin(
                channelId = viewModel.roomId,
                agoraUid = viewModel.agoraUid,
                video = isVideoRoom,
            )
        }
    }

    val exitAndCleanup: () -> Unit = {
        viewModel.leaveSeatIfOccupied()
        agoraManager.release()
        onExit()
    }

    BackHandler(onBack = exitAndCleanup)

    DisposableEffect(viewModel.roomId) {
        onDispose {
            viewModel.leaveSeatIfOccupied()
            agoraManager.release()
        }
    }

    LaunchedEffect(actionError) {
        val msg = actionError
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearError()
        }
    }

    LaunchedEffect(likePulse) {
        if (likePulse) {
            delay(180)
            likePulse = false
        }
    }

    val roomOrNull = (roomState as? UiState.Success)?.data
    val onSeatNow = remember(seatsByIndex, viewModel.currentUserId, viewModel.agoraUid) {
        seatsByIndex.values.any {
            it.uid == viewModel.currentUserId && it.agoraUid.toInt() == viewModel.agoraUid
        }
    }

    // Automatically close if host deletes the room
    LaunchedEffect(roomState) {
        if (roomState is UiState.Success && (roomState as UiState.Success<Room?>).data == null) {
            onExit()
        }
    }

    // Switch Agora client role between Broadcaster and Audience when seat state changes
    LaunchedEffect(onSeatNow, permissionsGranted, agoraStatus.isJoined) {
        if (onSeatNow != wasOnSeat) {
            wasOnSeat = onSeatNow
            viewModel.resetMute()
            if (permissionsGranted) {
                agoraManager.setBroadcasterMode(onSeatNow)
            }
        }
    }

    val isHost = roomOrNull?.hostUid == viewModel.currentUserId
    val seatCount = roomOrNull?.seatCountInt() ?: if (isVideoRoom) 4 else 8

    Scaffold(
        containerColor = ObsidianBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            RoomTopBar(
                title = roomOrNull?.title ?: "Live Stage",
                isHost = isHost,
                seatCount = seatCount,
                onBack = exitAndCleanup,
                onDecreaseSeats = { viewModel.resizeSeats(-1) },
                onIncreaseSeats = { viewModel.resizeSeats(1) },
                onRequestCloseRoom = { showCloseDialog = true },
            )
        },
        bottomBar = {
            RoomBottomControls(
                onSeat = onSeatNow,
                isMuted = isMuted,
                isVideoRoom = isVideoRoom,
                likes = roomOrNull?.likes ?: 0L,
                likePulse = likePulse,
                onToggleMute = {
                    viewModel.toggleMute { muted ->
                        agoraManager.setMuted(muted)
                    }
                },
                onSwitchCamera = { agoraManager.switchCamera() },
                onLike = {
                    likePulse = true
                    viewModel.sendLike()
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
            ) {
                // Agora secret missing info banner (graceful non-blocking notice)
                AnimatedVisibility(visible = !agoraStatus.isConfigured, enter = fadeIn(), exit = fadeOut()) {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = null,
                                tint = AmberGold,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.agora_missing_banner),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }

                // Runtime permission request banner if denied
                AnimatedVisibility(visible = !permissionsGranted, enter = fadeIn(), exit = fadeOut()) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(
                                    if (isVideoRoom) R.string.permission_camera_denied
                                    else R.string.permission_audio_denied
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = { permissionLauncher.launch(requiredPermissions) },
                                modifier = Modifier.testTag("grant_permissions_button"),
                            ) {
                                Text(stringResource(R.string.grant_permissions), color = AmberGold)
                            }
                        }
                    }
                }

                // Helpful stage hint
                Text(
                    text = stringResource(if (isHost) R.string.host_hint else R.string.audience_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )

                when (roomState) {
                    is UiState.Loading -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(color = MagentaGlow)
                        }
                    }

                    is UiState.Error -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = (roomState as UiState.Error).message,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.error,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    is UiState.Success -> {
                        val seatIndices = remember(seatCount) { (0 until seatCount).toList() }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(if (isVideoRoom) 2 else 4),
                            contentPadding = PaddingValues(16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(seatIndices, key = { it }) { seatIndex ->
                                val occupant = seatsByIndex[seatIndex]
                                val isSpeaking = occupant != null &&
                                    agoraStatus.speakingUids.contains(occupant.agoraUid.toInt())
                                val isCurrentUserSeat = occupant?.uid == viewModel.currentUserId &&
                                    occupant.agoraUid.toInt() == viewModel.agoraUid

                                if (isVideoRoom) {
                                    VideoSeatTile(
                                        index = seatIndex,
                                        occupant = occupant,
                                        isHostSeat = occupant?.uid == roomOrNull?.hostUid,
                                        isMe = isCurrentUserSeat,
                                        isSpeaking = isSpeaking,
                                        agoraConfigured = agoraStatus.isConfigured && permissionsGranted,
                                        agoraManager = agoraManager,
                                        onClick = { viewModel.tapSeat(seatIndex) },
                                    )
                                } else {
                                    AudioSeatTile(
                                        index = seatIndex,
                                        occupant = occupant,
                                        isHostSeat = occupant?.uid == roomOrNull?.hostUid,
                                        isMe = isCurrentUserSeat,
                                        isSpeaking = isSpeaking,
                                        onClick = { viewModel.tapSeat(seatIndex) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCloseDialog) {
        AlertDialog(
            onDismissRequest = { showCloseDialog = false },
            containerColor = SurfaceCardElevated,
            title = { Text(stringResource(R.string.confirm_close_room_title)) },
            text = { Text(stringResource(R.string.confirm_close_room_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showCloseDialog = false
                        viewModel.closeRoom(onClosed = {
                            agoraManager.release()
                            onExit()
                        })
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.testTag("confirm_close_room_button"),
                ) {
                    Text(stringResource(R.string.confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showCloseDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun RoomTopBar(
    title: String,
    isHost: Boolean,
    seatCount: Int,
    onBack: () -> Unit,
    onDecreaseSeats: () -> Unit,
    onIncreaseSeats: () -> Unit,
    onRequestCloseRoom: () -> Unit,
) {
    Surface(
        color = ObsidianBg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("leave_room_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.leave_room),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(TealLive)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = stringResource(R.string.room_badge_live),
                        style = MaterialTheme.typography.labelSmall,
                        color = TealLive,
                    )
                }
            }

            if (isHost) {
                IconButton(
                    onClick = onDecreaseSeats,
                    enabled = seatCount > Room.MIN_SEATS,
                    modifier = Modifier.testTag("decrease_seats_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RemoveCircleOutline,
                        contentDescription = stringResource(R.string.decrease_seats),
                        tint = if (seatCount > Room.MIN_SEATS) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                    )
                }
                Text(
                    text = seatCount.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = AmberGold,
                )
                IconButton(
                    onClick = onIncreaseSeats,
                    enabled = seatCount < Room.MAX_SEATS,
                    modifier = Modifier.testTag("increase_seats_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddCircleOutline,
                        contentDescription = stringResource(R.string.increase_seats),
                        tint = if (seatCount < Room.MAX_SEATS) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                    )
                }
                IconButton(
                    onClick = onRequestCloseRoom,
                    modifier = Modifier.testTag("close_room_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.close_room),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioSeatTile(
    index: Int,
    occupant: Seat?,
    isHostSeat: Boolean,
    isMe: Boolean,
    isSpeaking: Boolean,
    onClick: () -> Unit,
) {
    val ringColor = when {
        isSpeaking -> TealLive
        isHostSeat -> AmberGold
        isMe -> MagentaGlow
        else -> MaterialTheme.colorScheme.outline
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag("audio_seat_$index"),
    ) {
        Box(
            contentAlignment = Alignment.BottomCenter,
        ) {
            if (occupant == null) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(SurfaceCard)
                        .border(
                            width = 1.5.dp,
                            color = MaterialTheme.colorScheme.outline,
                            shape = CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.seat_empty),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                }
            } else {
                UserAvatarCircle(
                    name = occupant.name,
                    photoUrl = occupant.photo,
                    sizeDp = 64,
                    borderColor = ringColor,
                )
                if (isHostSeat || isMe) {
                    Surface(
                        color = if (isHostSeat) AmberGold else MagentaGlow,
                        shape = RoundedCornerShape(50.dp),
                    ) {
                        Text(
                            text = stringResource(if (isHostSeat) R.string.host_badge else R.string.you_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF1A0814),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = occupant?.name ?: stringResource(R.string.seat_label_format, index + 1),
            style = MaterialTheme.typography.labelMedium,
            color = if (occupant != null) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun VideoSeatTile(
    index: Int,
    occupant: Seat?,
    isHostSeat: Boolean,
    isMe: Boolean,
    isSpeaking: Boolean,
    agoraConfigured: Boolean,
    agoraManager: AgoraEngineManager,
    onClick: () -> Unit,
) {
    val borderColor = when {
        isSpeaking -> TealLive
        isHostSeat -> AmberGold
        isMe -> MagentaGlow
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.78f)
            .clip(RoundedCornerShape(20.dp))
            .background(SurfaceCard)
            .border(width = if (isSpeaking || isHostSeat) 2.dp else 1.dp, color = borderColor, shape = RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .testTag("video_seat_$index"),
        contentAlignment = Alignment.Center,
    ) {
        if (occupant == null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(SurfaceCardElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.seat_empty),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.seat_label_format, index + 1),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            if (agoraConfigured) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            setZOrderMediaOverlay(isMe)
                            if (isMe) {
                                agoraManager.setupLocalVideo(this)
                            } else {
                                agoraManager.setupRemoteVideo(this, occupant.agoraUid.toInt())
                            }
                        }
                    },
                    update = { view ->
                        if (isMe) {
                            agoraManager.setupLocalVideo(view)
                        } else {
                            agoraManager.setupRemoteVideo(view, occupant.agoraUid.toInt())
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                UserAvatarCircle(
                    name = occupant.name,
                    photoUrl = occupant.photo,
                    sizeDp = 72,
                    borderColor = borderColor,
                )
            }

            // Bottom gradient label strip
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, ObsidianBg.copy(alpha = 0.9f))
                        )
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isHostSeat || isMe) {
                        Surface(
                            color = if (isHostSeat) AmberGold else MagentaGlow,
                            shape = RoundedCornerShape(50.dp),
                        ) {
                            Text(
                                text = stringResource(if (isHostSeat) R.string.host_badge else R.string.you_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF1A0814),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Text(
                        text = occupant.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomBottomControls(
    onSeat: Boolean,
    isMuted: Boolean,
    isVideoRoom: Boolean,
    likes: Long,
    likePulse: Boolean,
    onToggleMute: () -> Unit,
    onSwitchCamera: () -> Unit,
    onLike: () -> Unit,
) {
    val heartScale by animateFloatAsState(
        targetValue = if (likePulse) 1.32f else 1f,
        animationSpec = spring(dampingRatio = 0.4f, stiffness = 500f),
        label = "heartScale",
    )

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 8.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(width = 1.dp, color = MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilledIconButton(
                onClick = onToggleMute,
                enabled = onSeat,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = if (isMuted) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    contentColor = if (isMuted) MaterialTheme.colorScheme.error else Color.White,
                    disabledContainerColor = SurfaceCard,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                ),
                modifier = Modifier
                    .size(54.dp)
                    .testTag("toggle_mute_button"),
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    contentDescription = stringResource(
                        if (isMuted) R.string.mic_unmute else R.string.mic_mute
                    ),
                )
            }

            if (isVideoRoom) {
                FilledIconButton(
                    onClick = onSwitchCamera,
                    enabled = onSeat,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = SurfaceCardElevated,
                        contentColor = AmberGold,
                        disabledContainerColor = SurfaceCard,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                    ),
                    modifier = Modifier
                        .size(54.dp)
                        .testTag("switch_camera_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cameraswitch,
                        contentDescription = stringResource(R.string.camera_flip),
                    )
                }
            }

            Button(
                onClick = onLike,
                shape = RoundedCornerShape(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("like_room_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = stringResource(R.string.like_room),
                    tint = MagentaGlow,
                    modifier = Modifier
                        .size(22.dp)
                        .scale(heartScale),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = likes.toString(),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                )
            }
        }
    }
}
