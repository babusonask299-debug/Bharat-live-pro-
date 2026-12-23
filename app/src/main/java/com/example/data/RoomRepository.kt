package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

class RoomRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    private fun buildRoomsQuery(
        filter: RoomFilter,
        pageSize: Long,
    ): Query {
        var query: Query = db.collection("rooms")
            .whereEqualTo("status", Room.STATUS_LIVE)
        when (filter) {
            RoomFilter.ALL -> Unit
            RoomFilter.AUDIO -> query = query.whereEqualTo("video", false)
            RoomFilter.VIDEO -> query = query.whereEqualTo("video", true)
        }
        return query
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(pageSize)
    }

    /**
     * Avoids an extra get() read on every sign-in: attempts a direct update() first
     * (0 billed reads for returning users) and creates the profile only on NOT_FOUND.
     */
    suspend fun upsertCurrentUserProfile(): Result<Unit> {
        val user = auth.currentUser
            ?: return Result.failure(IllegalStateException("Not signed in"))
        val uid = user.uid
        val docRef = db.collection("users").document(uid)
        val displayName = user.displayName?.trim().takeIf { !it.isNullOrBlank() }?.take(80) ?: "User"
        val photoUrl = user.photoUrl?.toString()?.takeIf { it.isNotBlank() }?.take(500)
        return try {
            val updates = mutableMapOf<String, Any>(
                "name" to displayName,
                "lastLogin" to FieldValue.serverTimestamp(),
            )
            if (photoUrl != null) {
                updates["photo"] = photoUrl
            }
            try {
                docRef.update(updates).await()
            } catch (notFound: FirebaseFirestoreException) {
                if (notFound.code != FirebaseFirestoreException.Code.NOT_FOUND) throw notFound
                val payload = mutableMapOf<String, Any>(
                    "uid" to uid,
                    "name" to displayName,
                    "lastLogin" to FieldValue.serverTimestamp(),
                    "createdAt" to FieldValue.serverTimestamp(),
                )
                if (photoUrl != null) {
                    payload["photo"] = photoUrl
                }
                docRef.set(payload).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, docRef.path)
            Result.failure(e)
        }
    }

    /**
     * Real-time listener for the first page of live rooms with server-side filter & sort.
     */
    fun observeFirstRoomsPage(
        filter: RoomFilter,
        pageSize: Long = Room.DEFAULT_PAGE_SIZE,
    ): Flow<RoomsPage> = flow {
        val uid = requireUserId()
        val path = "rooms"
        emitAll(
            buildRoomsQuery(filter, pageSize)
                .snapshots()
                .map { snapshot ->
                    val rooms = snapshot.toObjects(
                        Room::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                    val lastDoc = snapshot.documents.lastOrNull()
                    RoomsPage(
                        rooms = rooms,
                        lastVisible = lastDoc,
                        hasMore = snapshot.documents.size >= pageSize.toInt(),
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    /**
     * On-demand cursor pagination for older live rooms (single read batch, no persistent listener).
     */
    suspend fun loadNextRoomsPage(
        filter: RoomFilter,
        afterSnapshot: DocumentSnapshot,
        pageSize: Long = Room.DEFAULT_PAGE_SIZE,
    ): Result<RoomsPage> = try {
        requireUserId()
        val snapshot = buildRoomsQuery(filter, pageSize)
            .startAfter(afterSnapshot)
            .get()
            .await()
        val rooms = snapshot.toObjects(
            Room::class.java,
            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
        )
        Result.success(
            RoomsPage(
                rooms = rooms,
                lastVisible = snapshot.documents.lastOrNull() ?: afterSnapshot,
                hasMore = snapshot.documents.size >= pageSize.toInt(),
            )
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        handleFirestoreError(e, OperationType.LIST, "rooms")
        Result.failure(e)
    }

    fun observeRoom(roomId: String): Flow<Room?> = flow {
        val uid = requireUserId()
        val path = "rooms/$roomId"
        emitAll(
            db.collection("rooms").document(roomId)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) null
                    else snapshot.toObject(
                        Room::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    /**
     * Bounded real-time listener on the room's seats subcollection (max 12 documents).
     */
    fun observeSeats(roomId: String): Flow<Map<Int, Seat>> = flow {
        val uid = requireUserId()
        val path = "rooms/$roomId/seats"
        emitAll(
            db.collection("rooms").document(roomId)
                .collection("seats")
                .limit(Room.MAX_SEATS.toLong())
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        Seat::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).associateBy { it.seatIndexInt() }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == uid) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createRoom(title: String, video: Boolean): Result<Room> {
        var docPath = "rooms"
        return try {
            val uid = requireUserId()
            val user = auth.currentUser!!
            val hostName = user.displayName?.trim().takeIf { !it.isNullOrBlank() }?.take(80) ?: "Host"
            val sanitizedTitle = title.trim().ifBlank { "$hostName's Room" }.take(80)
            val seatCount = if (video) Room.DEFAULT_VIDEO_SEATS else Room.DEFAULT_AUDIO_SEATS

            val docRef = db.collection("rooms").document()
            docPath = docRef.path
            val payload = mapOf(
                "title" to sanitizedTitle,
                "hostUid" to uid,
                "hostName" to hostName,
                "status" to Room.STATUS_LIVE,
                "video" to video,
                "seatCount" to seatCount,
                "occupiedCount" to 0L,
                "likes" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(
                Room(
                    id = docRef.id,
                    title = sanitizedTitle,
                    hostUid = uid,
                    hostName = hostName,
                    status = Room.STATUS_LIVE,
                    video = video,
                    seatCount = seatCount,
                    occupiedCount = 0L,
                    likes = 0L,
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, docPath)
            Result.failure(e)
        }
    }

    /**
     * Atomically claims an empty seat, moves the user off their previous seat (if any),
     * or removes the caller's seat / removes a speaker (host only), keeping occupiedCount in sync.
     */
    suspend fun tapSeat(
        roomId: String,
        seatIndex: Int,
        agoraUid: Long,
        currentUserSeatIndex: Int?,
    ): Result<Unit> {
        val roomRef = db.collection("rooms").document(roomId)
        val seatsCol = roomRef.collection("seats")
        val targetSeatRef = seatsCol.document(seatIndex.toString())
        return try {
            val uid = requireUserId()
            val user = auth.currentUser!!
            val name = user.displayName?.trim().takeIf { !it.isNullOrBlank() }?.take(80) ?: "User"
            val photo = user.photoUrl?.toString()?.takeIf { it.isNotBlank() }?.take(500)

            db.runTransaction { tx ->
                // All reads strictly before writes
                val roomSnap = tx.get(roomRef)
                if (!roomSnap.exists()) return@runTransaction
                val hostUid = roomSnap.getString("hostUid") ?: ""
                val seatCount = (roomSnap.getLong("seatCount") ?: Room.DEFAULT_AUDIO_SEATS)
                    .toInt()
                    .coerceIn(Room.MIN_SEATS, Room.MAX_SEATS)
                if (seatIndex !in 0 until seatCount) return@runTransaction

                val currentOccupied = (roomSnap.getLong("occupiedCount") ?: 0L)
                    .coerceIn(0L, seatCount.toLong())
                val targetSnap = tx.get(targetSeatRef)
                val oldSeatRef = if (currentUserSeatIndex != null && currentUserSeatIndex != seatIndex) {
                    seatsCol.document(currentUserSeatIndex.toString())
                } else {
                    null
                }
                val oldSeatSnap = oldSeatRef?.let { tx.get(it) }

                if (targetSnap.exists()) {
                    val occupantUid = targetSnap.getString("uid") ?: ""
                    if (occupantUid == uid || hostUid == uid) {
                        tx.delete(targetSeatRef)
                        tx.update(
                            roomRef,
                            mapOf(
                                "occupiedCount" to (currentOccupied - 1L).coerceAtLeast(0L),
                                "updatedAt" to FieldValue.serverTimestamp(),
                            )
                        )
                    }
                } else {
                    var delta = 1L
                    if (oldSeatRef != null && oldSeatSnap != null && oldSeatSnap.exists()) {
                        val oldUid = oldSeatSnap.getString("uid") ?: ""
                        if (oldUid == uid) {
                            tx.delete(oldSeatRef)
                            delta = 0L
                        }
                    }
                    val seatPayload = mutableMapOf<String, Any>(
                        "uid" to uid,
                        "hostUid" to hostUid,
                        "name" to name,
                        "agoraUid" to agoraUid,
                        "seatIndex" to seatIndex.toLong(),
                        "joinedAt" to FieldValue.serverTimestamp(),
                    )
                    if (photo != null) {
                        seatPayload["photo"] = photo
                    }
                    tx.set(targetSeatRef, seatPayload)
                    tx.update(
                        roomRef,
                        mapOf(
                            "occupiedCount" to (currentOccupied + delta).coerceIn(0L, seatCount.toLong()),
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, targetSeatRef.path)
            Result.failure(e)
        }
    }

    suspend fun removeSeatIfMatchesAgoraUid(
        roomId: String,
        seatIndex: Int,
        agoraUid: Long,
    ): Result<Unit> {
        val roomRef = db.collection("rooms").document(roomId)
        val seatRef = roomRef.collection("seats").document(seatIndex.toString())
        return try {
            requireUserId()
            db.runTransaction { tx ->
                val roomSnap = tx.get(roomRef)
                val seatSnap = tx.get(seatRef)
                if (!roomSnap.exists() || !seatSnap.exists()) return@runTransaction
                val existingAgoraUid = seatSnap.getLong("agoraUid") ?: -1L
                if (existingAgoraUid != agoraUid) return@runTransaction
                val currentOccupied = (roomSnap.getLong("occupiedCount") ?: 0L).coerceAtLeast(0L)
                tx.delete(seatRef)
                tx.update(
                    roomRef,
                    mapOf(
                        "occupiedCount" to (currentOccupied - 1L).coerceAtLeast(0L),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, seatRef.path)
            Result.failure(e)
        }
    }

    /**
     * Atomically resizes seatCount and removes any seat documents beyond the new capacity.
     */
    suspend fun resizeSeats(roomId: String, delta: Int): Result<Unit> {
        val roomRef = db.collection("rooms").document(roomId)
        val seatsCol = roomRef.collection("seats")
        return try {
            val uid = requireUserId()
            db.runTransaction { tx ->
                val roomSnap = tx.get(roomRef)
                if (!roomSnap.exists()) return@runTransaction
                val hostUid = roomSnap.getString("hostUid") ?: ""
                if (hostUid != uid) {
                    throw IllegalStateException("Only the host can resize seats.")
                }
                val currentCount = (roomSnap.getLong("seatCount") ?: Room.DEFAULT_AUDIO_SEATS).toInt()
                val nextCount = (currentCount + delta).coerceIn(Room.MIN_SEATS, Room.MAX_SEATS)
                val currentOccupied = (roomSnap.getLong("occupiedCount") ?: 0L).coerceAtLeast(0L)

                val refsToCheck = if (nextCount < currentCount) {
                    (nextCount until currentCount).map { idx -> seatsCol.document(idx.toString()) }
                } else {
                    emptyList()
                }
                val snapsToDelete = refsToCheck
                    .map { ref -> ref to tx.get(ref) }
                    .filter { (_, snap) -> snap.exists() }

                snapsToDelete.forEach { (ref, _) -> tx.delete(ref) }
                val nextOccupied = (currentOccupied - snapsToDelete.size.toLong())
                    .coerceIn(0L, nextCount.toLong())

                tx.update(
                    roomRef,
                    mapOf(
                        "seatCount" to nextCount.toLong(),
                        "occupiedCount" to nextOccupied,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, roomRef.path)
            Result.failure(e)
        }
    }

    suspend fun incrementLikes(roomId: String): Result<Unit> {
        val docRef = db.collection("rooms").document(roomId)
        return try {
            requireUserId()
            docRef.update(
                mapOf(
                    "likes" to FieldValue.increment(1L),
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, docRef.path)
            Result.failure(e)
        }
    }

    /**
     * Atomically deletes all seat subcollection documents and the parent room in one WriteBatch
     * so no orphaned seat documents remain.
     */
    suspend fun closeRoom(roomId: String): Result<Unit> {
        val roomRef = db.collection("rooms").document(roomId)
        return try {
            requireUserId()
            val seatsSnap = roomRef.collection("seats")
                .limit(Room.MAX_SEATS.toLong())
                .get()
                .await()
            val batch = db.batch()
            seatsSnap.documents.forEach { doc -> batch.delete(doc.reference) }
            batch.delete(roomRef)
            batch.commit().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, roomRef.path)
            Result.failure(e)
        }
    }
}
