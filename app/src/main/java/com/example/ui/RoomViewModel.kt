package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Room
import com.example.data.RoomRepository
import com.example.data.Seat
import com.example.data.UiState
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

class RoomViewModel(
    private val repository: RoomRepository,
    val roomId: String,
    val currentUserId: String,
) : ViewModel() {

    val agoraUid: Int = Random.nextInt(1, 1_000_000_000)

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    val roomState: StateFlow<UiState<Room?>> = repository.observeRoom(roomId)
        .map<Room?, UiState<Room?>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing room=$roomId", rootError)
            emit(UiState.Error(rootError.message ?: "Lost connection to room"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val seatsState: StateFlow<Map<Int, Seat>> = repository.observeSeats(roomId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing seats for room=$roomId", rootError)
            emit(emptyMap())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyMap(),
        )

    fun clearError() {
        _actionError.value = null
    }

    fun toggleMute(onMutedChanged: (Boolean) -> Unit) {
        val next = !_isMuted.value
        _isMuted.value = next
        onMutedChanged(next)
    }

    fun resetMute() {
        _isMuted.value = false
    }

    fun tapSeat(seatIndex: Int) {
        val currentUserSeatIndex = seatsState.value.entries
            .firstOrNull { (_, seat) -> seat.uid == currentUserId }
            ?.key
        viewModelScope.launch {
            repository.tapSeat(
                roomId = roomId,
                seatIndex = seatIndex,
                agoraUid = agoraUid.toLong(),
                currentUserSeatIndex = currentUserSeatIndex,
            ).onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Could not update seat"
            }
        }
    }

    fun resizeSeats(delta: Int) {
        viewModelScope.launch {
            repository.resizeSeats(roomId = roomId, delta = delta)
                .onFailure { err ->
                    _actionError.value = err.localizedMessage ?: "Could not resize seats"
                }
        }
    }

    fun sendLike() {
        viewModelScope.launch {
            repository.incrementLikes(roomId = roomId)
                .onFailure { err ->
                    _actionError.value = err.localizedMessage ?: "Could not send like"
                }
        }
    }

    fun closeRoom(onClosed: () -> Unit) {
        viewModelScope.launch {
            repository.closeRoom(roomId = roomId)
                .onSuccess { onClosed() }
                .onFailure { err ->
                    _actionError.value = err.localizedMessage ?: "Could not close room"
                }
        }
    }

    fun leaveSeatIfOccupied() {
        val seatIndex = seatsState.value.entries
            .firstOrNull { (_, seat) -> seat.agoraUid.toInt() == agoraUid }
            ?.key
            ?: return
        viewModelScope.launch {
            withContext(NonCancellable) {
                repository.removeSeatIfMatchesAgoraUid(
                    roomId = roomId,
                    seatIndex = seatIndex,
                    agoraUid = agoraUid.toLong(),
                )
            }
        }
    }

    companion object {
        private const val TAG = "RoomViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
