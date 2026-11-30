package com.github.jayteealao.crumbs.db

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.jayteealao.crumbs.data.DeletedBookmark
import com.github.jayteealao.crumbs.data.SyncProgress
import com.github.jayteealao.twitter.models.TagEntity
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TweetTagCrossRef
import com.github.jayteealao.twitter.models.TwitterUserEntity
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AccountCorpusWipeTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun count(table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use {
            it.moveToFirst()
            it.getInt(0)
        }

    @Test
    fun wipesTheXCorpusAndCursor_keepsTagsRedditAndTombstones() =
        runTest {
            val dao = db.tweetDao()
            dao.insertTwitterUser(
                TwitterUserEntity(
                    id = "u1",
                    name = "T",
                    username = "t",
                    profileImageUrl = null,
                    verified = false,
                    verifiedType = null,
                    description = null,
                    mentionedIn = null,
                ),
            )
            dao.insertTweet(
                TweetEntity(
                    id = "t1",
                    text = "hello",
                    createdAt = "2026-01-01T00:00:00.000Z",
                    authorId = "u1",
                    conversationId = "t1",
                    inReplyToUserId = null,
                    lang = "en",
                ),
            )
            dao.insertTag(TagEntity("reading"))
            dao.insertTweetTag(TweetTagCrossRef("t1", "reading"))
            db.deletedBookmarkDao().insert(DeletedBookmark("r1", "reddit", 1L))
            db.syncProgressDao().upsert(
                SyncProgress(
                    uid = "uid-a",
                    lastHighCursorCreatedAt = null,
                    lastHighCursorTweetId = null,
                    lastLowCursorCreatedAt = null,
                    lastLowCursorTweetId = null,
                    totalBatchesIngested = 1,
                    lastUpdatedAtMs = 1L,
                ),
            )
            db.openHelper.writableDatabase.execSQL(
                "INSERT INTO reddit_posts (" +
                    db.openHelper.readableDatabase
                        .query("PRAGMA table_info(reddit_posts)")
                        .use { c ->
                            buildList { while (c.moveToNext()) if (c.getInt(3) == 1) add(c.getString(1)) }
                        }.also { redditCols = it }
                        .joinToString(",") { "`$it`" } +
                    ") VALUES (" + redditCols.joinToString(",") { "'x'" } + ")",
            )

            db.clearAccountCorpus()

            assertEquals(0, count("tweetEntity"))
            assertEquals(0, count("twitterUser"))
            assertEquals(0, count("sync_progress"))
            assertEquals(0, count("tweet_tags"))
            assertEquals(1, count("tags"))
            assertEquals(1, count("reddit_posts"))
            assertEquals(1, count("deleted_bookmarks"))
        }

    private var redditCols: List<String> = emptyList()
}
