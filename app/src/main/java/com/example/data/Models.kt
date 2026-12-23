package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val uid: String = "",
    val name: String = "User",
    val photo: String? = null,
    @ServerTimestamp val lastLogin: Timestamp? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
)

@Keep
@IgnoreExtraProperties
data class Seat(
    @DocumentId val id: String = "",
    val uid: String = "",
    val hostUid: String = "",
    val name: String = "User",
    val photo: String? = null,
    val agoraUid: Long = 0L,
    val seatIndex: Long = 0L,
    @ServerTimestamp val joinedAt: Timestamp? = null,
) {
    fun seatIndexInt(): Int = seatIndex.toInt().coerceIn(0, Room.MAX_SEATS - 1)
}

@Keep
@IgnoreExtraProperties
data class Room(
    @DocumentId val id: String = "",
    val title: String = "",
    val hostUid: String = "",
    val hostName: String = "Host",
    val status: String = STATUS_LIVE,
    val video: Boolean = false,
    val seatCount: Long = DEFAULT_AUDIO_SEATS,
    val occupiedCount: Long = 0L,
    val likes: Long = 0L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun seatCountInt(): Int = seatCount.toInt().coerceIn(MIN_SEATS, MAX_SEATS)

    fun occupiedCountInt(): Int = occupiedCount.toInt().coerceIn(0, seatCountInt())

    companion object {
        const val STATUS_LIVE = "LIVE"
        const val MIN_SEATS = 2
        const val MAX_SEATS = 12
        const val DEFAULT_AUDIO_SEATS = 8L
        const val DEFAULT_VIDEO_SEATS = 4L
        const val DEFAULT_PAGE_SIZE = 20L
    }
}

data class RoomsPage(
    val rooms: List<Room>,
    val lastVisible: DocumentSnapshot?,
    val hasMore: Boolean,
)

enum class RoomFilter {
    ALL, AUDIO, VIDEO
}

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}
