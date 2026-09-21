package com.github.jayteealao.crumbs.data

import android.app.Application
import android.content.Context
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.github.jayteealao.crumbs.db.AppDatabase
import com.github.jayteealao.reddit.data.RedditDao
import com.github.jayteealao.reddit.models.RedditPostData
import com.github.jayteealao.reddit.models.RedditPostEntity
import com.github.jayteealao.reddit.models.RedditTagCrossRef
import com.github.jayteealao.twitter.models.TagEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pins the Reddit TYPE-filter predicate to the card's content-type rule
 * (`RedditPostData.toBookmark`): VIDEO = `is_video`, IMAGE = a real thumbnail, ARTICLE = an
 * external link post, TEXT = a self post with neither, THREAD = never for a Reddit post.
 * Before the predicate landed, every type chip on the Reddit tab returned the unfiltered feed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RedditDaoTypeFilterTest {
    private lateinit var db: AppDatabase
    private lateinit var dao: RedditDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db =
            Room
                .inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        dao = db.redditDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun post(
        id: String,
        isSelf: Boolean,
        isVideo: Boolean,
        thumbnail: String?,
        order: Int,
    ) = RedditPostEntity(
        id = id,
        name = "t3_$id",
        title = "title-$id",
        selftext = "",
        author = "tester",
        subreddit = "test",
        subredditPrefixed = "r/test",
        createdUtc = 1_700_000_000L,
        url = "https://example.com/$id",
        permalink = "/r/test/comments/$id",
        thumbnail = thumbnail,
        numComments = 0,
        score = 0,
        isSelf = isSelf,
        isVideo = isVideo,
        domain = "example.com",
        linkFlairText = null,
        gilded = 0,
        over18 = false,
        order = order,
    )

    private suspend fun seedOneOfEach() {
        dao.insertPosts(
            listOf(
                post("video", isSelf = false, isVideo = true, thumbnail = "https://i.redd.it/v.jpg", order = 4),
                post("image", isSelf = false, isVideo = false, thumbnail = "https://i.redd.it/i.jpg", order = 3),
                post("link", isSelf = false, isVideo = false, thumbnail = "default", order = 2),
                post("text", isSelf = true, isVideo = false, thumbnail = "self", order = 1),
            ),
        )
    }

    @Test
    fun typePredicate_partitionsPostsByCardContentType() =
        runTest {
            seedOneOfEach()

            assertEquals(setOf("video", "image", "link", "text"), idsFor("ALL"))
            assertEquals(setOf("video"), idsFor("VIDEO"))
            assertEquals(setOf("image"), idsFor("IMAGE"))
            assertEquals(setOf("link"), idsFor("ARTICLE"))
            assertEquals(setOf("text"), idsFor("TEXT"))
        }

    @Test
    fun threadType_neverMatchesARedditPost() =
        runTest {
            seedOneOfEach()

            assertEquals(emptySet<String>(), idsFor("THREAD"))
        }

    @Test
    fun nullThumbnailSelfPost_isText_andNullThumbnailLinkPost_isArticle() =
        runTest {
            dao.insertPosts(
                listOf(
                    post("self-null", isSelf = true, isVideo = false, thumbnail = null, order = 2),
                    post("link-null", isSelf = false, isVideo = false, thumbnail = null, order = 1),
                ),
            )

            assertEquals(setOf("self-null"), idsFor("TEXT"))
            assertEquals(setOf("link-null"), idsFor("ARTICLE"))
            assertEquals(emptySet<String>(), idsFor("IMAGE"))
        }

    @Test
    fun tagQuery_appliesTheSameTypePredicate() =
        runTest {
            seedOneOfEach()
            db.tweetDao().insertTag(TagEntity("pinned"))
            dao.insertRedditTagCrossRef(RedditTagCrossRef(postId = "video", tagName = "pinned"))
            dao.insertRedditTagCrossRef(RedditTagCrossRef(postId = "text", tagName = "pinned"))

            assertEquals(setOf("video", "text"), idsForTags(listOf("pinned"), "ALL"))
            assertEquals(setOf("video"), idsForTags(listOf("pinned"), "VIDEO"))
            assertEquals(emptySet<String>(), idsForTags(listOf("pinned"), "IMAGE"))
        }

    private suspend fun idsFor(type: String): Set<String> = load(dao.getPostsTombstoneAware(type))

    private suspend fun idsForTags(
        tags: List<String>,
        type: String,
    ): Set<String> = load(dao.getPostsByTagsTombstoneAware(tags, type))

    private suspend fun load(source: PagingSource<Int, RedditPostData>): Set<String> {
        val page =
            source.load(
                PagingSource.LoadParams.Refresh(key = null, loadSize = 50, placeholdersEnabled = false),
            ) as PagingSource.LoadResult.Page
        return page.data.map { it.post.id }.toSet()
    }
}
