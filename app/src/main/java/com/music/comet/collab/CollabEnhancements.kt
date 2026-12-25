package com.music.comet.collab

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import com.music.comet.R
import com.music.comet.data.spotify.LocalPlaylistStore
import com.music.comet.download.Downloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.util.Date
import java.util.UUID

data class CollabComment(
    val id: String,
    val authorUid: String,
    val authorName: String,
    val text: String,
    val createdAtMs: Long,
)

data class CollabActivityEntry(
    val id: String,
    val actorUid: String,
    val actorName: String,
    val action: String,
    val summary: String,
    val createdAtMs: Long,
)

data class CollabInviteOptions(
    val singleUse: Boolean = false,
    val expiresInHours: Int? = null,
) {
    fun expiryTimestamp(nowMs: Long = System.currentTimeMillis()): Timestamp? =
        expiresInHours?.takeIf { it > 0 }?.let {
            Timestamp(Date(nowMs + it * 3_600_000L))
        }
}

object CollabVotingLogic {
    fun toggleUpvote(currentUpvoters: List<String>, uid: String): List<String> {
        if (uid.isBlank()) return currentUpvoters
        return if (uid in currentUpvoters) currentUpvoters.filterNot { it == uid }
        else (currentUpvoters + uid).distinct().take(50)
    }

    fun isInviteUsable(
        active: Boolean,
        singleUse: Boolean,
        usedByUid: String?,
        expiresAtMs: Long?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!active) return false
        if (singleUse && !usedByUid.isNullOrBlank()) return false
        if (expiresAtMs != null && expiresAtMs <= nowMs) return false
        return true
    }

    fun formatActivitySummary(actorName: String, action: String, detail: String = ""): String {
        val actor = actorName.trim().ifEmpty { "Someone" }
        val suffix = detail.trim().take(80)
        return when (action) {
            "created" -> "$actor created this playlist"
            "joined" -> "$actor joined"
            "left" -> "$actor left"
            "removed_member" -> if (suffix.isNotEmpty()) "$actor removed $suffix" else "$actor removed a member"
            "added_song" -> if (suffix.isNotEmpty()) "$actor added $suffix" else "$actor added a song"
            "removed_song" -> if (suffix.isNotEmpty()) "$actor removed $suffix" else "$actor removed a song"
            "reordered" -> "$actor reordered the playlist"
            "commented" -> if (suffix.isNotEmpty()) "$actor commented on $suffix" else "$actor commented"
            "revoked_invite" -> "$actor revoked the invite link"
            else -> "$actor updated the playlist"
        }.take(160)
    }
}

/**
 * Extended collaborative playlist operations: voting, comments, activity feed,
 * expiring/one-time invites, duplicate to local playlists, and offline download all.
 */
object CollabPlaylistExtras {
    private const val COL_COMMENTS = "comments"
    private const val COL_ACTIVITY = "activity"

    private fun firestore(context: Context): FirebaseFirestore {
        val dbId = context.getString(R.string.firestore_database_id).trim()
        return if (dbId.isEmpty() || dbId == "(default)") {
            FirebaseFirestore.getInstance()
        } else {
            FirebaseFirestore.getInstance(dbId)
        }
    }

    private fun currentUser() =
        FirebaseAuth.getInstance().currentUser?.takeIf { it.uid.isNotBlank() }
            ?: throw IllegalStateException("Sign in required")

    private fun displayName(uid: String): String {
        val user = FirebaseAuth.getInstance().currentUser
        return (user?.displayName?.trim().takeIf { !it.isNullOrEmpty() }
            ?: user?.email?.substringBefore("@")?.trim().takeIf { !it.isNullOrEmpty() }
            ?: uid.take(8))
            .take(80)
    }

    suspend fun toggleUpvote(
        context: Context,
        playlistId: String,
        itemId: String,
        currentUpvoters: List<String>,
    ): Result<List<String>> = guard {
        val user = currentUser()
        val updated = CollabVotingLogic.toggleUpvote(currentUpvoters, user.uid)
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(CollabPlaylistRepository.COL_ITEMS)
            .document(itemId)
            .update(
                mapOf(
                    "upvoterIds" to updated,
                    "updatedAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()
        updated
    }

    fun observeComments(
        context: Context,
        playlistId: String,
        itemId: String,
    ): Flow<List<CollabComment>> =
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(CollabPlaylistRepository.COL_ITEMS)
            .document(itemId)
            .collection(COL_COMMENTS)
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .snapshots()
            .map { snap -> snap.documents.mapNotNull { it.toCommentOrNull() } }

    suspend fun addComment(
        context: Context,
        playlistId: String,
        itemId: String,
        songTitle: String,
        text: String,
    ): Result<Unit> = guard {
        val user = currentUser()
        val clean = text.trim().take(300)
        require(clean.isNotEmpty()) { "Comment cannot be empty" }
        val name = displayName(user.uid)
        val commentId = "cm_" + UUID.randomUUID().toString().replace("-", "").take(16)
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(CollabPlaylistRepository.COL_ITEMS)
            .document(itemId)
            .collection(COL_COMMENTS)
            .document(commentId)
            .set(
                mapOf(
                    "authorUid" to user.uid,
                    "authorName" to name,
                    "text" to clean,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()
        runCatching { logActivity(context, playlistId, "commented", songTitle) }
    }

    suspend fun deleteComment(
        context: Context,
        playlistId: String,
        itemId: String,
        commentId: String,
    ): Result<Unit> = guard {
        currentUser()
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(CollabPlaylistRepository.COL_ITEMS)
            .document(itemId)
            .collection(COL_COMMENTS)
            .document(commentId)
            .delete()
            .await()
    }

    fun observeActivity(context: Context, playlistId: String): Flow<List<CollabActivityEntry>> =
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(COL_ACTIVITY)
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(40)
            .snapshots()
            .map { snap -> snap.documents.mapNotNull { it.toActivityOrNull() } }

    suspend fun logActivity(
        context: Context,
        playlistId: String,
        action: String,
        detail: String = "",
    ): Result<Unit> = guard {
        val user = currentUser()
        val name = displayName(user.uid)
        val activityId = "ac_" + UUID.randomUUID().toString().replace("-", "").take(16)
        val summary = CollabVotingLogic.formatActivitySummary(name, action, detail)
        firestore(context)
            .collection(CollabPlaylistRepository.COL_PLAYLISTS)
            .document(playlistId)
            .collection(COL_ACTIVITY)
            .document(activityId)
            .set(
                mapOf(
                    "actorUid" to user.uid,
                    "actorName" to name,
                    "action" to action,
                    "summary" to summary,
                    "createdAt" to FieldValue.serverTimestamp(),
                ),
            )
            .await()
    }

    suspend fun regenerateInviteWithOptions(
        context: Context,
        playlist: CollabPlaylist,
        options: CollabInviteOptions,
    ): Result<String> = guard {
        val user = currentUser()
        require(playlist.isOwner(user.uid)) { "Only the owner can manage invites" }
        val db = firestore(context)
        val newCode = CollabInviteCodes.generate()
        val oldCode = playlist.inviteCode?.takeIf { it.isNotBlank() }
        val oldExists = oldCode != null &&
            runCatching { db.collection(CollabPlaylistRepository.COL_INVITES).document(oldCode).get().await().exists() }
                .getOrDefault(false)
        val inviteData = buildMap<String, Any> {
            put("code", newCode)
            put("playlistId", playlist.id)
            put("playlistTitle", playlist.title)
            put("ownerId", user.uid)
            put("active", true)
            put("singleUse", options.singleUse)
            options.expiryTimestamp()?.let { put("expiresAt", it) }
            put("createdAt", FieldValue.serverTimestamp())
            put("updatedAt", FieldValue.serverTimestamp())
        }
        val batch = db.batch()
        if (oldCode != null && oldExists) {
            batch.update(
                db.collection(CollabPlaylistRepository.COL_INVITES).document(oldCode),
                mapOf("active" to false, "updatedAt" to FieldValue.serverTimestamp()),
            )
        }
        batch.set(db.collection(CollabPlaylistRepository.COL_INVITES).document(newCode), inviteData)
        batch.update(
            db.collection(CollabPlaylistRepository.COL_PLAYLISTS).document(playlist.id),
            mapOf(
                "inviteCode" to newCode,
                "inviteEnabled" to true,
                "updatedAt" to FieldValue.serverTimestamp(),
            ),
        )
        batch.commit().await()
        newCode
    }

    fun duplicateToLocalPlaylist(playlist: CollabPlaylist, items: List<CollabPlaylistItem>): String {
        val copyTitle = "${playlist.title} (Copy)".take(100)
        LocalPlaylistStore.savePlaylist(copyTitle, items.map { it.toSong() })
        return copyTitle
    }

    fun downloadAllForOffline(context: Context, playlist: CollabPlaylist, items: List<CollabPlaylistItem>): Int {
        val songs = items.map { it.toSong() }
        songs.forEach { Downloads.enqueue(context, it, playlist.title) }
        return songs.size
    }

    private suspend inline fun <T> guard(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun DocumentSnapshot.toCommentOrNull(): CollabComment? {
        if (!exists()) return null
        val text = getString("text")?.takeIf { it.isNotBlank() } ?: return null
        return CollabComment(
            id = id,
            authorUid = getString("authorUid").orEmpty(),
            authorName = getString("authorName").orEmpty(),
            text = text,
            createdAtMs = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: 0L,
        )
    }

    private fun DocumentSnapshot.toActivityOrNull(): CollabActivityEntry? {
        if (!exists()) return null
        val summary = getString("summary")?.takeIf { it.isNotBlank() } ?: return null
        return CollabActivityEntry(
            id = id,
            actorUid = getString("actorUid").orEmpty(),
            actorName = getString("actorName").orEmpty(),
            action = getString("action").orEmpty(),
            summary = summary,
            createdAtMs = getTimestamp("createdAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                ?.toDate()?.time ?: 0L,
        )
    }
}

/**
 * Local notification hook for collaborative playlist joins/song additions.
 * Note: background push delivery when the app is killed requires deploying an FCM server trigger.
 */
object CollabUpdateNotifier {
    const val CHANNEL_ID = "comet_collab_updates"

    fun notifyChange(context: Context, title: String, body: String, notificationId: Int = 4801) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.collab_notif_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.collab_notif_channel_desc)
                },
            )
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(notificationId, notif) }
    }
}
