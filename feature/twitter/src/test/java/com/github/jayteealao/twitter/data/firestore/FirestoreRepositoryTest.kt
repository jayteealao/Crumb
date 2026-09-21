package com.github.jayteealao.twitter.data.firestore

import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.AggregateQuery
import com.google.firebase.firestore.AggregateQuerySnapshot
import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import timber.log.Timber

/**
 * Direct (non-facade) coverage for [FirestoreRepository.getServerBookmarkCount] — the
 * `net = total - referenced - deleted` aggregate-count netting introduced alongside the
 * reconciliation feature (the `deleted` subtraction is the DI-10 fix). The three
 * `CollectionReference/Query.count()` aggregate RPCs are mocked individually so the
 * subtraction itself — not just the mocked facade in [SyncReconcilerTest] — is exercised.
 *
 * Also covers [FirestoreRepository.getAllTweetIds], the id walk that once returned an empty
 * set for every document written without the camelCase `tweetId` alias: a legacy doc is
 * invisible, a `referenced` doc is skipped, a short page ends the walk, a full page continues
 * through `startAfter`, and a read failure is swallowed into an empty set. Because the walk
 * catches every `Exception`, a capturing [Timber.Tree] turns its `Timber.e` line into an
 * assertion; without it a wrong stub (a `MockKException`) would pass as "no ids".
 *
 * Robolectric is required only because the Firestore SDK touches Android internals during
 * class loading (same rationale as [SyncStatusRepositoryTest]); no Activity or UI involved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirestoreRepositoryTest {
    private lateinit var db: FirebaseFirestore
    private lateinit var auth: FirebaseAuth
    private lateinit var tweetsCollection: CollectionReference
    private lateinit var repository: FirestoreRepository

    /** Every Timber line as (priority, message); planted per test, uprooted after. */
    private val logLines = mutableListOf<Pair<Int, String>>()
    private val capturingTree =
        object : Timber.Tree() {
            override fun log(
                priority: Int,
                tag: String?,
                message: String,
                t: Throwable?,
            ) {
                logLines += priority to message
            }
        }

    @Before
    fun setUp() {
        Timber.plant(capturingTree)
        db = mockk()
        auth = mockk()
        val user = mockk<FirebaseUser>()
        every { user.uid } returns "uid1"
        every { auth.currentUser } returns user

        val usersCollection = mockk<CollectionReference>()
        val userDoc = mockk<DocumentReference>()
        tweetsCollection = mockk()
        every { db.collection("users") } returns usersCollection
        every { usersCollection.document("uid1") } returns userDoc
        every { userDoc.collection("tweets") } returns tweetsCollection

        repository = FirestoreRepository(db, auth)
    }

    @After
    fun tearDown() {
        Timber.uprootAll()
    }

    private fun errorLines(): List<String> = logLines.filter { it.first == Log.ERROR }.map { it.second }

    /**
     * Stubs one page of the `getAllTweetIds` walk on [query]:
     * `query.limit(n).get().await()` yields a snapshot of [docs]. When [next] is given, the
     * page is treated as full and `query.startAfter(lastDoc)` returns [next], whose own page
     * the caller stubs with another call. Returns [query] for `verify` calls.
     */
    private fun stubPage(
        query: Query,
        docs: List<DocumentSnapshot>,
        next: Query? = null,
    ): Query {
        val snapshot = mockk<QuerySnapshot>()
        every { query.limit(any()) } returns query
        every { query.get() } returns Tasks.forResult(snapshot)
        every { snapshot.isEmpty } returns docs.isEmpty()
        every { snapshot.documents } returns docs
        if (next != null) every { query.startAfter(any<DocumentSnapshot>()) } returns next
        return query
    }

    /** The first page query hanging off `tweetsCollection.orderBy(documentId())`. */
    private fun firstPageQuery(): Query {
        val query = mockk<Query>()
        every { tweetsCollection.orderBy(any<FieldPath>()) } returns query
        return query
    }

    /** One tweet document as the walk reads it: only `tweetId` and `referenced` are touched. */
    private fun doc(
        tweetId: String?,
        referenced: Boolean? = null,
    ): DocumentSnapshot {
        val snapshot = mockk<DocumentSnapshot>()
        every { snapshot.getString("tweetId") } returns tweetId
        every { snapshot.getBoolean("referenced") } returns referenced
        return snapshot
    }

    /** Stubs `query.count().get(AggregateSource.SERVER).await().count == value`. */
    private fun stubCount(
        query: Query,
        value: Long,
    ) {
        val aggQuery = mockk<AggregateQuery>()
        val snapshot = mockk<AggregateQuerySnapshot>()
        every { query.count() } returns aggQuery
        every { aggQuery.get(AggregateSource.SERVER) } returns Tasks.forResult(snapshot)
        every { snapshot.count } returns value
    }

    @Test
    fun getServerBookmarkCount_netsTotalMinusReferencedMinusDeleted() =
        runTest {
            val referencedQuery = mockk<Query>()
            val deletedQuery = mockk<Query>()
            every { tweetsCollection.whereEqualTo("referenced", true) } returns referencedQuery
            every { tweetsCollection.whereEqualTo("deleted", true) } returns deletedQuery

            stubCount(tweetsCollection, 1000L)
            stubCount(referencedQuery, 120L)
            stubCount(deletedQuery, 30L)

            val result = repository.getServerBookmarkCount()

            assertTrue(result.isSuccess)
            // 1000 - 120 - 30 = 850 — proves both the referenced AND the deleted subtraction
            // (the latter is the DI-10 fix; a regression back to `total - referenced` would
            // report 880 here instead).
            assertEquals(850L, result.getOrNull())
        }

    @Test
    fun getServerBookmarkCount_zeroReferencedAndDeleted_netsToTotal() =
        runTest {
            val referencedQuery = mockk<Query>()
            val deletedQuery = mockk<Query>()
            every { tweetsCollection.whereEqualTo("referenced", true) } returns referencedQuery
            every { tweetsCollection.whereEqualTo("deleted", true) } returns deletedQuery

            stubCount(tweetsCollection, 500L)
            stubCount(referencedQuery, 0L)
            stubCount(deletedQuery, 0L)

            val result = repository.getServerBookmarkCount()

            assertEquals(500L, result.getOrNull())
        }

    @Test
    fun getServerBookmarkCount_aggregateFailure_returnsFailureResult() =
        runTest {
            every { tweetsCollection.count() } throws RuntimeException("boom")

            val result = repository.getServerBookmarkCount()

            assertTrue(
                "a failed aggregate query must surface as Result.failure so the caller can reset the reconcile gate",
                result.isFailure,
            )
        }

    // ---- getAllTweetIds ----

    @Test
    fun getAllTweetIds_readsOnlyDocsThatCarryTheCamelCaseAlias() =
        runTest {
            // t1: server-written dual-shape doc. null: legacy snake_case-only doc (no alias,
            // the mechanism behind "bookmarks never sync"). t3: a quoted body, not a bookmark.
            stubPage(firstPageQuery(), listOf(doc("t1"), doc(null), doc("t3", referenced = true)))

            val ids = repository.getAllTweetIds()

            assertEquals(setOf("t1"), ids)
            assertEquals("no swallowed exception: $logLines", emptyList<String>(), errorLines())
        }

    @Test
    fun getAllTweetIds_shortPageEndsTheWalk() =
        runTest {
            val page = stubPage(firstPageQuery(), listOf(doc("t1"), doc("t2")))

            val ids = repository.getAllTweetIds()

            assertEquals(setOf("t1", "t2"), ids)
            verify(exactly = 1) { page.get() }
            verify(exactly = 0) { page.startAfter(any<DocumentSnapshot>()) }
            assertEquals(emptyList<String>(), errorLines())
        }

    @Test
    fun getAllTweetIds_fullPageContinuesViaStartAfter() =
        runTest {
            val secondPage = stubPage(mockk<Query>(), listOf(doc("t2")))
            val firstPage = stubPage(firstPageQuery(), List(500) { doc("t1") }, next = secondPage)

            val ids = repository.getAllTweetIds()

            assertEquals(setOf("t1", "t2"), ids)
            verify(exactly = 1) { firstPage.get() }
            verify(exactly = 1) { firstPage.startAfter(any<DocumentSnapshot>()) }
            verify(exactly = 1) { secondPage.get() }
            assertEquals(emptyList<String>(), errorLines())
        }

    @Test
    fun getAllTweetIds_readFailure_returnsEmptySetAndLogsTheError() =
        runTest {
            val page = firstPageQuery()
            every { page.limit(any()) } returns page
            every { page.get() } throws RuntimeException("boom")

            val ids = repository.getAllTweetIds()

            assertEquals(emptySet<String>(), ids)
            val errors = errorLines()
            assertEquals("exactly one error line, got: $logLines", 1, errors.size)
            assertTrue(errors.single(), errors.single().contains("Error fetching tweet IDs"))
        }
}
