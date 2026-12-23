package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.Room
import com.example.data.RoomFilter
import com.example.data.RoomRepository
import com.example.data.UiState
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class LobbyViewModel(
    private val repository: RoomRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _selectedFilter = MutableStateFlow(RoomFilter.ALL)
    val selectedFilter: StateFlow<RoomFilter> = _selectedFilter.asStateFlow()

    private val _olderRooms = MutableStateFlow<List<Room>>(emptyList())
    private val _hasMore = MutableStateFlow(false)
    val hasMore: StateFlow<Boolean> = _hasMore.asStateFlow()

    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    private var firstPageCursor: DocumentSnapshot? = null
    private var olderPageCursor: DocumentSnapshot? = null

    private val _isCreating = MutableStateFlow(false)
    val isCreating: StateFlow<Boolean> = _isCreating.asStateFlow()

    private val _transientError = MutableStateFlow<String?>(null)
    val transientError: StateFlow<String?> = _transientError.asStateFlow()

    private val firstPageState: StateFlow<UiState<List<Room>>> = _selectedFilter
        .flatMapLatest { filter ->
            repository.observeFirstRoomsPage(filter = filter, pageSize = Room.DEFAULT_PAGE_SIZE)
                .onEach { page ->
                    firstPageCursor = page.lastVisible
                    if (_olderRooms.value.isEmpty()) {
                        _hasMore.value = page.hasMore
                    }
                }
                .map<_, UiState<List<Room>>> { page -> UiState.Success(page.rooms) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing rooms for user=$currentUserId", rootError)
                    emit(UiState.Error(rootError.message ?: "Failed to load live rooms"))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading,
        )

    val roomsState: StateFlow<UiState<List<Room>>> = combine(
        firstPageState,
        _olderRooms,
    ) { liveState, older ->
        when (liveState) {
            is UiState.Success -> {
                val liveIds = liveState.data.mapTo(HashSet()) { it.id }
                val merged = liveState.data + older.filterNot { it.id in liveIds }
                UiState.Success(merged)
            }
            else -> liveState
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = UiState.Loading,
    )

    init {
        viewModelScope.launch {
            repository.upsertCurrentUserProfile()
        }
    }

    fun selectFilter(filter: RoomFilter) {
        if (_selectedFilter.value == filter) return
        _olderRooms.value = emptyList()
        firstPageCursor = null
        olderPageCursor = null
        _hasMore.value = false
        _selectedFilter.value = filter
    }

    fun loadMoreRooms() {
        val cursor = olderPageCursor ?: firstPageCursor ?: return
        if (_isLoadingMore.value || !_hasMore.value) return
        _isLoadingMore.value = true
        val activeFilter = _selectedFilter.value
        viewModelScope.launch {
            val result = repository.loadNextRoomsPage(
                filter = activeFilter,
                afterSnapshot = cursor,
                pageSize = Room.DEFAULT_PAGE_SIZE,
            )
            _isLoadingMore.value = false
            result.onSuccess { page ->
                if (_selectedFilter.value == activeFilter) {
                    olderPageCursor = page.lastVisible
                    _hasMore.value = page.hasMore
                    val existingIds = _olderRooms.value.mapTo(HashSet()) { it.id }
                    _olderRooms.value = _olderRooms.value + page.rooms.filterNot { it.id in existingIds }
                }
            }.onFailure { err ->
                _transientError.value = err.localizedMessage ?: "Failed to load more rooms"
            }
        }
    }

    fun clearError() {
        _transientError.value = null
    }

    fun createRoom(
        title: String,
        video: Boolean,
        onRoomCreated: (Room) -> Unit,
    ) {
        if (_isCreating.value) return
        _isCreating.value = true
        _transientError.value = null
        viewModelScope.launch {
            val result = repository.createRoom(title = title, video = video)
            _isCreating.value = false
            result.onSuccess { room ->
                onRoomCreated(room)
            }.onFailure { error ->
                _transientError.value = error.localizedMessage ?: "Could not create room"
            }
        }
    }

    companion object {
        private const val TAG = "LobbyViewModel"
        private const val STOP_TIMEOUT_MILLIS = 5000L
    }
}
