package com.github.jayteealao.crumbs.screens

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.jayteealao.crumbs.db.AppDatabase
import com.github.jayteealao.twitter.models.TweetEntity
import com.github.jayteealao.twitter.models.TwitterUserEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The replies query behind the tweet detail returns bookmarked rows only. A quoted body is
 * stored in the same conversation with `referenced = true`; without the filter it rendered as
 * a reply row and flipped a single tweet to thread chrome.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThreadDetailRepliesQueryTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        db.tweetDao().insertTwitterUser(
            TwitterUserEntity(
                id = "user1",
                name = "Test User",
                username = "testuser",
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
        createdAt: String,
        referenced: Boolean = false,
    ) = TweetEntity(
        id = id,
        text = "Tweet $id",
        createdAt = createdAt,
        authorId = "user1",
        conversationId = "convo",
        inReplyToUserId = null,
        lang = "en",
        referenced = referenced,
    )

    @Test
    fun tweetsByConversationId_excludesReferencedRows() =
        runTest {
            val dao = db.tweetDao()
            dao.insertTweet(tweet("root", "2024-01-01T00:00:00.000Z"))
            dao.insertTweet(tweet("reply", "2024-01-01T00:01:00.000Z"))
            dao.insertTweet(tweet("quoted-body", "2024-01-01T00:02:00.000Z", referenced = true))

            val rows = dao.tweetsByConversationId("convo").first()

            assertEquals(listOf("root", "reply"), rows.map { it.tweet.id })
        }
}
