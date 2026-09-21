package com.github.jayteealao.crumbs.data

import android.app.Application
import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.jayteealao.crumbs.db.AppDatabase
import com.github.jayteealao.twitter.data.TweetDao
import com.github.jayteealao.twitter.data.toBookmark
import com.github.jayteealao.twitter.models.TagEntity
import com.github.jayteealao.twitter.models.TweetData
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TweetTagCrossRef
import com.github.jayteealao.twitter.models.TwitterUserEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the `thread_count` projection every `TweetData` query carries and the mapper's
 * `isThread` rule on top of it: `threadCount` is the number of bookmarked (`referenced = 0`)
 * tweets in the row's conversation, this one included, and `isThread` is true for a reply
 * (`conversation_id <> id`) or a conversation with another bookmarked tweet. The load-bearing
 * invariant is that the flag agrees with the DAO's THREAD type filter row for row, and that
 * a page carries the count in the page query itself, never one statement per card.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
// Bare Application (not CrumbApplication) so this pure Room test skips Hilt / Firebase init.
@Config(sdk = [34], application = Application::class)
class TweetDaoThreadCountTest {
    private lateinit var db: AppDatabase
    private lateinit var dao: TweetDao
    private val statements = mutableListOf<String>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                // Direct executor so the statement list fills synchronously with each query.
                .setQueryCallback({ sql, _ -> statements += sql }, { it.run() })
                .build()
        dao = db.tweetDao()
        dao.insertTwitterUser(
            TwitterUserEntity(
                id = "u1",
                name = "Tester",
                username = "tester",
                profileImageUrl = null,
                verified = false,
                verifiedType = null,
                description = null,
                mentionedIn = null,
            ),
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun tweet(
        id: String,
        conversationId: String = id,
        referenced: Boolean = false,
    ) = TweetEntity(
        id = id,
        text = "text $id",
        createdAt = "2026-01-01T00:00:00.000Z",
        authorId = "u1",
        conversationId = conversationId,
        inReplyToUserId = null,
        lang = "en",
        referenced = referenced,
        retrievedAt = 1_000L,
    )

    private suspend fun page(
        type: String,
        loadSize: Int = 50,
    ): List<TweetData> {
        val page =
            dao.getTweetsTombstoneAware(type).load(
                PagingSource.LoadParams.Refresh(key = null, loadSize = loadSize, placeholdersEnabled = false),
            ) as PagingSource.LoadResult.Page
        return page.data
    }

    private suspend fun idsFor(type: String): Set<String> = page(type).map { it.tweet.id }.toSet()

    private fun List<TweetData>.byId(id: String): TweetData = first { it.tweet.id == id }

    @Test
    fun conversationPair_countsBoth() =
        runTest {
            dao.insertTweet(tweet("root", conversationId = "root"))
            dao.insertTweet(tweet("reply", conversationId = "root"))

            val rows = page("ALL")
            assertEquals(2, rows.byId("root").threadCount)
            assertEquals(2, rows.byId("reply").threadCount)
            assertTrue(rows.byId("root").toBookmark().isThread)
            assertTrue(rows.byId("reply").toBookmark().isThread)
        }

    @Test
    fun loneReply_countsOne_isThreadByConversation() =
        runTest {
            dao.insertTweet(tweet("reply2", conversationId = "absent-root"))

            val row = page("ALL").byId("reply2")
            assertEquals(1, row.threadCount)
            val bookmark = row.toBookmark()
            assertTrue(bookmark.isThread)
            assertEquals(1, bookmark.threadCount)
        }

    @Test
    fun plainTweet_countsOne_isNotThread() =
        runTest {
            dao.insertTweet(tweet("plain"))

            val row = page("ALL").byId("plain")
            assertEquals(1, row.threadCount)
            assertFalse(row.toBookmark().isThread)
        }

    @Test
    fun threadPage_equalsMapperRule() =
        runTest {
            // (a) a two-tweet conversation, (b) a lone reply, (c) a plain tweet, ...
            dao.insertTweet(tweet("root", conversationId = "root"))
            dao.insertTweet(tweet("reply", conversationId = "root"))
            dao.insertTweet(tweet("reply2", conversationId = "absent-root"))
            dao.insertTweet(tweet("plain"))
            // ... a tombstoned sibling (still counted: neither side reads deleted_bookmarks),
            dao.insertTweet(tweet("root-b", conversationId = "root-b"))
            dao.insertTweet(tweet("reply-b", conversationId = "root-b"))
            db.deletedBookmarkDao().insert(DeletedBookmark("reply-b", "twitter", 123L))
            // ... a referenced sibling (a quoted body; not a bookmark, so not counted),
            dao.insertTweet(tweet("root-c", conversationId = "root-c"))
            dao.insertTweet(tweet("quoted-c", conversationId = "root-c", referenced = true))
            // ... and two legacy rows with a blank conversation id.
            dao.insertTweet(tweet("blank-1", conversationId = ""))
            dao.insertTweet(tweet("blank-2", conversationId = ""))

            val all = page("ALL")
            val mirrored =
                all
                    .filter { it.tweet.conversationId != it.tweet.id || it.threadCount > 1 }
                    .map { it.tweet.id }
                    .toSet()
            assertEquals(mirrored, idsFor("THREAD"))
            assertEquals(all.filter { it.toBookmark().isThread }.map { it.tweet.id }.toSet(), idsFor("THREAD"))
            assertEquals(setOf("root", "reply", "reply2", "root-b", "blank-1", "blank-2"), idsFor("THREAD"))

            // The tombstoned sibling still counts on both sides.
            assertEquals(2, all.byId("root-b").threadCount)
            // The referenced sibling does not.
            assertEquals(1, all.byId("root-c").threadCount)
            assertFalse(all.byId("root-c").toBookmark().isThread)
            // Blank-id rows are listed under THREAD by the predicate, but count only themselves.
            assertEquals(1, all.byId("blank-1").threadCount)
            assertEquals(1, all.byId("blank-2").threadCount)
            assertTrue(all.byId("blank-1").toBookmark().isThread)
        }

    @Test
    fun pageLoad_statementCount_isIndependentOfRowCount() =
        runTest {
            dao.insertTweet(tweet("warm-1"))
            val oneRow = feedStatementsForRefreshPage()

            // A conversation of 5 plus 14 plain tweets: 20 rows, no quotes, so the nested
            // quotedTweets.author relation is never issued in either window.
            repeat(5) { dao.insertTweet(tweet("conv-$it", conversationId = "conv-0")) }
            repeat(14) { dao.insertTweet(tweet("plain-$it")) }
            val twentyRows = feedStatementsForRefreshPage()

            assertEquals(20, page("ALL", loadSize = 20).size)
            assertTrue("the page query carrying thread_count was not observed", oneRow.any { it.contains("thread_count") })
            // Room issues one count query, one page query and one query per relation; the
            // count rides inside the page query, so the total does not move with the rows.
            assertEquals(oneRow.size, twentyRows.size)
        }

    /**
     * One warm-up load registers the invalidation observer (temp triggers and the
     * modification-log reads), then a clean Refresh page of 20 is loaded and only the
     * SELECT statements against the feed tables are kept.
     */
    private suspend fun feedStatementsForRefreshPage(): List<String> {
        page("ALL", loadSize = 20)
        statements.clear()
        page("ALL", loadSize = 20)
        val feedTables =
            listOf(
                "tweetEntity",
                "twitterUser",
                "tweetPublicMetrics",
                "tweetMedia",
                "tweetIncludes",
                "tweetTextEntityAnnotation",
                "tweetReferencedTweets",
            )
        return statements
            .filter { it.trimStart().startsWith("SELECT", ignoreCase = true) }
            .filter { sql -> feedTables.any { sql.contains(it, ignoreCase = true) } }
            .also { statements.clear() }
    }

    @Test
    fun everyTweetDataQuery_projectsThreadCount() =
        runTest {
            dao.insertTweet(tweet("root", conversationId = "root"))
            dao.insertTweet(tweet("reply", conversationId = "root"))
            dao.insertTweet(tweet("plain"))
            dao.insertTag(TagEntity("t"))
            dao.insertTweetTag(TweetTagCrossRef("root", "t"))
            dao.insertTweetTag(TweetTagCrossRef("reply", "t"))

            val tagged =
                dao.getTweetsByTagsTombstoneAware(listOf("t"), "ALL").load(
                    PagingSource.LoadParams.Refresh(key = null, loadSize = 50, placeholdersEnabled = false),
                ) as PagingSource.LoadResult.Page
            assertEquals(mapOf("root" to 2, "reply" to 2), tagged.data.associate { it.tweet.id to it.threadCount })

            assertEquals(2, dao.getTweetById("reply")!!.threadCount)
            assertEquals(1, dao.getTweetById("plain")!!.threadCount)

            val conversation = dao.tweetsByConversationId("root").first()
            assertEquals(listOf(2, 2), conversation.map { it.threadCount })

            val hits = db.tweetFtsDao().search("text").first()
            assertEquals(mapOf("root" to 2, "reply" to 2, "plain" to 1), hits.associate { it.tweet.id to it.threadCount })

            val legacy =
                dao.getTweets().load(
                    PagingSource.LoadParams.Refresh(key = null, loadSize = 50, placeholdersEnabled = false),
                ) as PagingSource.LoadResult.Page
            assertEquals(mapOf("root" to 2, "reply" to 2, "plain" to 1), legacy.data.associate { it.tweet.id to it.threadCount })
        }
}
