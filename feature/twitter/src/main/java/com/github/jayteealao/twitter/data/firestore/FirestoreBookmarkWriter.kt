package com.github.jayteealao.twitter.data.firestore

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The device's only writes to the server bookmark corpus: the per-item delete
 * decisions (confirm, undo, keep). Split from [FirestoreRepository], which keeps
 * the read side (enumeration, entity assembly and counts).
 */
@Singleton
class FirestoreBookmarkWriter
    @Inject
    constructor(
        private val db: FirebaseFirestore,
        private val auth: FirebaseAuth,
    ) {
        private fun tweetsCol(uid: String): CollectionReference = db.collection("users").document(uid).collection("tweets")

        /**
         * Swipe-right (confirm-delete) write. Stamps the user's per-item decision on
         * the server doc so the next daily poll skips it. `FieldValue.serverTimestamp()`
         * is monotonic and drift-free across devices; Firestore queues offline.
         */
        suspend fun markDeleted(tweetId: String): Unit =
            withContext(Dispatchers.IO) {
                val uid =
                    auth.currentUser?.uid ?: run {
                        Timber.w("markDeleted called before authentication; tweetId=$tweetId")
                        return@withContext
                    }
                try {
                    tweetsCol(uid)
                        .document(tweetId)
                        .update(
                            mapOf(
                                "deleted" to true,
                                "deletedAt" to FieldValue.serverTimestamp(),
                            ),
                        ).await()
                } catch (e: Exception) {
                    // Caller swallows; Room-side tombstone is the source of UI truth.
                    Timber.w(e, "markDeleted: Firestore update failed for tweetId=$tweetId")
                    throw e
                }
            }

        /**
         * Undo of a confirmed delete. Reverses [markDeleted] so the server aggregate count,
         * the poll's pending-delete diff and every other device stop treating the bookmark
         * as deleted. Best-effort like its counterpart; the caller swallows failures.
         */
        suspend fun clearDeleted(tweetId: String): Unit =
            withContext(Dispatchers.IO) {
                val uid =
                    auth.currentUser?.uid ?: run {
                        Timber.w("clearDeleted called before authentication; tweetId=$tweetId")
                        return@withContext
                    }
                try {
                    tweetsCol(uid)
                        .document(tweetId)
                        .update(
                            mapOf(
                                "deleted" to false,
                                "deletedAt" to FieldValue.delete(),
                            ),
                        ).await()
                } catch (e: Exception) {
                    Timber.w(e, "clearDeleted: Firestore update failed for tweetId=$tweetId")
                    throw e
                }
            }

        /**
         * Swipe-left (cancel-pending-delete) write. Clears the server-side flag so
         * the row returns to normal styling on the next poll.
         */
        suspend fun cancelPendingDelete(tweetId: String): Unit =
            withContext(Dispatchers.IO) {
                val uid =
                    auth.currentUser?.uid ?: run {
                        Timber.w("cancelPendingDelete called before authentication; tweetId=$tweetId")
                        return@withContext
                    }
                try {
                    tweetsCol(uid)
                        .document(tweetId)
                        .update("pending_delete", false)
                        .await()
                } catch (e: Exception) {
                    Timber.w(e, "cancelPendingDelete: Firestore update failed for tweetId=$tweetId")
                    throw e
                }
            }
    }
