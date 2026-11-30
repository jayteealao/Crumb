package com.github.jayteealao.twitter.data.firestore

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.util.CustomClassMapper
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * Wire-shape coverage for the Firestore reader models: the documents the server poll writes
 * (raw snake_case X-API payload plus camelCase aliases), the legacy snake_case-only documents
 * that predate the aliases, and metrics documents with explicit-null counts.
 *
 * Each fixture map is pushed through `CustomClassMapper.convertToCustomClass`, the exact
 * function `DocumentSnapshot.toObject` / `QuerySnapshot.toObjects` call in the production
 * path (Firebase BOM 34.13.0 / firebase-firestore 26.3.0; public static in the resolved AAR).
 * Mocking `toObjects` would bypass the mapper, and the mapper is what these tests are about:
 * the sync once read nothing because no camelCase key was written, and later drowned the IO
 * thread in one "No setter/field for <key>" warning per unknown key per document.
 *
 * A stubbed [DocumentReference] is mandatory: every model declares `@DocumentId val
 * documentId`, and the mapper populates it from `documentRef.getId()` on every deserialize.
 *
 * Robolectric is required because the SDK logs through `android.util.Log` and the zero-warning
 * assertions read [ShadowLog]; no Activity or UI is involved.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FirestoreModelsWireShapeTest {
    private val docRef = mockk<DocumentReference>()

    @Before
    fun setUp() {
        every { docRef.id } returns "doc-1"
        every { docRef.path } returns "users/uid1/tweets/doc-1"
        ShadowLog.clear()
    }

    private fun <T> read(
        doc: Map<String, Any?>,
        clazz: Class<T>,
    ): T = CustomClassMapper.convertToCustomClass(doc, clazz, docRef)

    private fun firestoreWarnings(): List<String> =
        ShadowLog.getLogsForTag("Firestore").map { it.msg }.filter { it.contains("No setter/field") }

    // ---- fixtures: mirror the writer contract in functions/src/lib/poll.ts and ----
    // ---- functions/src/lib/media-attribution.ts. Numbers are Long: Firestore hands ----
    // ---- the mapper Long and the mapper narrows to Int.                            ----

    private fun dualShapeTweetDoc(): Map<String, Any?> =
        mapOf(
            "id" to "t1",
            "text" to "hello world",
            "author_id" to "u1",
            "created_at" to "2026-01-01T00:00:00.000Z",
            "conversation_id" to "t1",
            "edit_history_tweet_ids" to listOf("t1"),
            "tweetId" to "t1",
            "authorId" to "u1",
            "createdAt" to "2026-01-01T00:00:00.000Z",
            "conversationId" to "t1",
            "pending_delete" to false,
            "retrievedAt" to Timestamp(1_700_000_000L, 0),
        )

    private fun legacyTweetDoc(): Map<String, Any?> =
        dualShapeTweetDoc().filterKeys {
            it !in setOf("tweetId", "authorId", "createdAt", "conversationId", "pending_delete", "retrievedAt")
        }

    private fun metricsDocWithNullCounts(): Map<String, Any?> =
        mapOf(
            "like_count" to 0L,
            "retweet_count" to 0L,
            "reply_count" to 3L,
            "quote_count" to 0L,
            "bookmark_count" to 0L,
            "impression_count" to 0L,
            "tweetId" to "t1",
            "likeCount" to null,
            "retweetCount" to null,
            "replyCount" to 3L,
            "quoteCount" to null,
            "bookmarkCount" to null,
            "impressionCount" to null,
        )

    private fun userDoc(): Map<String, Any?> =
        mapOf(
            "id" to "u1",
            "username" to "tester",
            "name" to "Tester",
            "profile_image_url" to "https://img/u1.jpg",
            "public_metrics" to
                mapOf(
                    "followers_count" to 10L,
                    "following_count" to 5L,
                    "tweet_count" to 100L,
                    "listed_count" to 1L,
                ),
            "userId" to "u1",
            "profileImageUrl" to "https://img/u1.jpg",
            "followersCount" to 10L,
            "followingCount" to 5L,
            "tweetCount" to 100L,
            "listedCount" to 1L,
        )

    private fun includesRefDoc(): Map<String, Any?> =
        mapOf(
            "tweetId" to "t1",
            "kind" to "referenced_tweet",
            "type" to "quoted",
            "referencedId" to "q1",
            "referencedTweetId" to "q1",
        )

    private fun includesRefDocLegacy(): Map<String, Any?> = includesRefDoc().filterKeys { it != "referencedTweetId" }

    private fun includesMediaDoc(): Map<String, Any?> =
        mapOf(
            "tweetId" to "t1",
            "mediaKey" to "mk-video",
            "kind" to "media",
        )

    private fun mediaDoc(): Map<String, Any?> =
        mapOf(
            "media_key" to "mk-video",
            "type" to "video",
            "preview_image_url" to "https://img/poster.jpg",
            "duration_ms" to 5000L,
            "mediaKey" to "mk-video",
            "previewImageUrl" to "https://img/poster.jpg",
            "durationMs" to 5000L,
            "variants" to
                listOf(
                    // The writer's camelCase variant (media-attribution.ts mediaDocData).
                    mapOf("bitRate" to 0L, "contentType" to "application/x-mpegURL", "url" to "https://v/master.m3u8"),
                    // A raw-spread snake_case variant from a legacy document.
                    mapOf("bit_rate" to 832000L, "content_type" to "video/mp4", "url" to "https://v/832.mp4"),
                ),
        )

    private fun allFixtures(): List<Pair<Map<String, Any?>, Class<*>>> =
        listOf(
            dualShapeTweetDoc() to FirestoreTweet::class.java,
            legacyTweetDoc() to FirestoreTweet::class.java,
            metricsDocWithNullCounts() to FirestoreMetrics::class.java,
            userDoc() to FirestoreUser::class.java,
            includesRefDoc() to FirestoreIncludes::class.java,
            includesMediaDoc() to FirestoreIncludes::class.java,
            mediaDoc() to FirestoreMedia::class.java,
        )

    // ---- mapping ----

    @Test
    fun dualShapeTweetDoc_mapsCamelCaseAndIgnoresSnakeCase() {
        val tweet = read(dualShapeTweetDoc(), FirestoreTweet::class.java)

        assertEquals("t1", tweet.tweetId)
        assertEquals("u1", tweet.authorId)
        assertEquals("2026-01-01T00:00:00.000Z", tweet.createdAt)
        assertEquals("t1", tweet.conversationId)
        assertEquals("hello world", tweet.text)
        assertEquals(false, tweet.pendingDelete)
        assertNotNull("retrievedAt is a Firestore Timestamp on server-written docs", tweet.retrievedAt)
        assertEquals("@DocumentId is populated from the document reference", "doc-1", tweet.documentId)
    }

    @Test
    fun legacySnakeCaseOnlyTweetDoc_yieldsEmptyTweetId() {
        // The mechanism behind "bookmarks never sync": a doc written without the camelCase
        // aliases deserializes cleanly but carries no id, so the reader sees nothing.
        val tweet = read(legacyTweetDoc(), FirestoreTweet::class.java)

        assertEquals("", tweet.tweetId)
        assertEquals("", tweet.authorId)
        assertEquals("", tweet.createdAt)
        assertEquals("plain keys still map on a legacy doc", "hello world", tweet.text)
        assertNull(tweet.pendingDelete)
        assertNull(tweet.retrievedAt)
    }

    @Test
    fun metricsDocWithExplicitNullCounts_deserializesWithoutThrowing() {
        val metrics = read(metricsDocWithNullCounts(), FirestoreMetrics::class.java)

        assertEquals("t1", metrics.tweetId)
        assertNull("an explicit null must land as null, not throw on a primitive setter", metrics.likeCount)
        assertNull(metrics.retweetCount)
        assertNull(metrics.quoteCount)
        assertNull(metrics.bookmarkCount)
        assertNull(metrics.impressionCount)
        assertEquals("a Long count narrows to Int", 3, metrics.replyCount)

        val row = metrics.toTweetPublicMetrics()
        assertNull(row.likeCount)
        assertNull(row.viewCount)
        assertEquals(3, row.replyCount)
        assertEquals("t1", row.tweetId)
    }

    @Test
    fun userDoc_mapsCamelCaseAliasesAndNestedMetricsAreIgnored() {
        val user = read(userDoc(), FirestoreUser::class.java)

        assertEquals("u1", user.userId)
        assertEquals("tester", user.username)
        assertEquals("Tester", user.name)
        assertEquals("https://img/u1.jpg", user.profileImageUrl)
        assertEquals(10, user.followersCount)
        assertEquals(5, user.followingCount)
        assertEquals("doc-1", user.documentId)
    }

    @Test
    fun mediaDocVariants_reconcileCamelCaseAndSnakeCaseKeys() {
        val media = read(mediaDoc(), FirestoreMedia::class.java)

        assertEquals("the media join is keyed on documentId (mediaKey path segment)", "doc-1", media.documentId)
        assertEquals("mk-video", media.mediaKey)
        assertEquals("video", media.type)
        assertEquals("https://img/poster.jpg", media.previewImageUrl)
        assertEquals(5000, media.durationMs)
        assertNull("server media docs carry no tweetId; the assembler threads the parent id", media.tweetId)

        val entity = media.toTweetMediaEntity("t1")
        assertEquals("t1", entity.tweetId)
        val variants = entity.videoVariants
        assertNotNull(variants)
        assertEquals("both the camelCase and the legacy snake_case variant map reconcile", 2, variants!!.size)
        assertEquals("application/x-mpegURL", variants[0].contentType)
        assertEquals(0, variants[0].bitRate)
        assertEquals("video/mp4", variants[1].contentType)
        assertEquals(832000, variants[1].bitRate)
        assertEquals("https://v/832.mp4", variants[1].url)
    }

    @Test
    fun mediaDocWithExplicitNullDuration_deserializesWithoutThrowing() {
        // Most photo media docs carry an explicit null duration; a primitive Int setter would
        // throw and abort the whole batch, the same shape as the old metrics crash.
        val doc = mediaDoc() + mapOf("durationMs" to null, "duration_ms" to null)
        val media = read(doc, FirestoreMedia::class.java)

        assertNull("an explicit null must land as null, not throw on a primitive setter", media.durationMs)
        assertEquals("the Room column is non-null, so the entity coalesces null to 0", 0, media.toTweetMediaEntity("t1").durationMs)
    }

    @Test
    fun includesDoc_referencedTweetIdComesOnlyFromTheCamelCaseAlias() {
        val dual = read(includesRefDoc(), FirestoreIncludes::class.java)
        assertEquals("q1", dual.referencedTweetId)
        assertEquals("quoted", dual.type)
        assertEquals("referenced_tweet", dual.kind)
        assertEquals("t1", dual.tweetId)

        // A doc that carries only the server's original `referencedId` key hydrates no quote:
        // the second shape mismatch behind the sync defect, pinned so the alias is never dropped.
        val legacy = read(includesRefDocLegacy(), FirestoreIncludes::class.java)
        assertNull(legacy.referencedTweetId)
        assertEquals("t1", legacy.tweetId)

        val mediaJunction = read(includesMediaDoc(), FirestoreIncludes::class.java)
        assertEquals("mk-video", mediaJunction.mediaKey)
        assertEquals("media", mediaJunction.kind)
    }

    // ---- annotation contract ----

    @Test
    fun everyFirestoreModel_carriesIgnoreExtraProperties() {
        val models =
            listOf(
                FirestoreTweet::class.java,
                FirestoreUser::class.java,
                FirestoreMedia::class.java,
                FirestoreMetrics::class.java,
                FirestoreIncludes::class.java,
                FirestoreTextAnnotation::class.java,
            )
        models.forEach { clazz ->
            assertTrue(
                "${clazz.simpleName} must carry @IgnoreExtraProperties or every snake_case key logs a warning per doc",
                clazz.isAnnotationPresent(IgnoreExtraProperties::class.java),
            )
        }
    }

    // ---- log signal ----

    @Test
    fun dualShapeDocs_logNoUnknownPropertyWarning() {
        allFixtures().forEach { (doc, clazz) -> read(doc, clazz) }

        val warnings = firestoreWarnings()
        assertTrue("expected zero unknown-property warnings, got: $warnings", warnings.isEmpty())
    }

    @Test
    fun modelWithoutIgnoreExtraProperties_logsOneWarning_controlCase() {
        // Proves the zero-count assertion above observes the real sink: without the
        // annotation the mapper writes Log.w("Firestore", …) for the unknown key.
        val bean = read(mapOf("tweetId" to "t1", "author_id" to "u1"), UnannotatedDoc::class.java)

        assertEquals("t1", bean.tweetId)
        val warnings = firestoreWarnings()
        assertEquals("exactly one warning for the one unknown key, got: $warnings", 1, warnings.size)
        assertTrue(warnings.single(), warnings.single().contains("No setter/field for author_id"))
    }

    // ---- assembly ----

    @Test
    fun dualShapeDocs_assembleIntoOneTweetEntities() {
        val tweet = read(dualShapeTweetDoc(), FirestoreTweet::class.java)
        val user = read(userDoc(), FirestoreUser::class.java)
        val metrics = read(metricsDocWithNullCounts(), FirestoreMetrics::class.java)
        val ref = read(includesRefDoc(), FirestoreIncludes::class.java)
        val mediaJunction = read(includesMediaDoc(), FirestoreIncludes::class.java)
        val media = read(mediaDoc(), FirestoreMedia::class.java)

        val assembled =
            assembleTweetEntities(
                firestoreTweet = tweet,
                users = mapOf(user.userId to user),
                metrics = mapOf(tweet.tweetId to metrics),
                includes = mapOf(tweet.tweetId to listOf(ref, mediaJunction)),
                media = mapOf(tweet.tweetId to listOf(media)),
                textAnnotations = emptyMap(),
                quotedTweets = emptyMap(),
                quotedAuthors = emptyMap(),
            )

        assertNotNull("assembly succeeds when the author doc deserialized with its userId", assembled)
        val entities = requireNotNull(assembled)
        assertEquals("t1", entities.tweetEntity.id)
        assertFalse(entities.tweetEntity.pendingDelete)
        assertEquals("u1", entities.twitterUserEntity.single().id)
        assertEquals(3, entities.tweetPublicMetrics.replyCount)
        assertNull(entities.tweetPublicMetrics.likeCount)
        assertEquals("t1", entities.tweetMediaEntity.single().tweetId)
        assertEquals("mk-video", entities.mediaKeys.single().mediaKey)
        val referenced = entities.tweetReferencedTweets.single()
        assertEquals("quoted", referenced.referencedTweets.type)
        assertEquals("q1", referenced.referencedTweets.id)
        assertNull("no quoted body was supplied, so the reference carries a null tweet", referenced.tweet)
    }
}

/** Control bean for the warning-sink test: no `@IgnoreExtraProperties`, one known property. */
class UnannotatedDoc {
    var tweetId: String = ""
}
