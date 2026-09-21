package com.github.jayteealao.crumbs.db

import android.content.Context
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.github.jayteealao.crumbs.db.MIGRATION_10_11
import com.github.jayteealao.crumbs.db.MIGRATION_11_12
import com.github.jayteealao.crumbs.db.MIGRATION_12_13
import com.github.jayteealao.crumbs.db.MIGRATION_13_14
import com.github.jayteealao.crumbs.db.MIGRATION_14_15
import com.github.jayteealao.crumbs.db.MIGRATION_15_16
import com.github.jayteealao.crumbs.db.MIGRATION_16_17
import com.github.jayteealao.crumbs.db.MIGRATION_17_18
import com.github.jayteealao.crumbs.db.MIGRATION_18_19
import com.github.jayteealao.crumbs.db.MIGRATION_19_20
import com.github.jayteealao.crumbs.db.MIGRATION_2_3
import com.github.jayteealao.crumbs.db.MIGRATION_3_4
import com.github.jayteealao.crumbs.db.MIGRATION_4_5
import com.github.jayteealao.crumbs.db.MIGRATION_5_6
import com.github.jayteealao.crumbs.db.MIGRATION_6_7
import com.github.jayteealao.crumbs.db.MIGRATION_7_8
import com.github.jayteealao.crumbs.db.MIGRATION_8_9
import com.github.jayteealao.crumbs.db.MIGRATION_9_10
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every schema migration 2→20 replayed against the exported schema JSON under Robolectric,
 * so a broken migration fails the PR gate's `testDebugUnitTest` rather than surfacing only
 * on a device run (this suite used to be instrumented-only and gated nothing in CI).
 */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            AppDatabase::class.java,
            emptyList(),
            AbsolutePathNamedOpenHelperFactory(InstrumentationRegistry.getInstrumentation().targetContext),
        )

    @Test
    fun migrate2To3_createsTagsAndTweetTagsTablesWithIndexes() {
        // Create a v2 database with a tweetEntity row so we can later verify
        // that tweet_tags respects its FK back to tweetEntity.
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`) " +
                    "VALUES ('tweet-1', 'hello', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1)",
            )
            close()
        }

        // MIGRATION_2_3 declared the tweet_tags FK against `tweetentity` (lower case) while
        // 3.json records `tweetEntity`, so the v3 schema is unattainable from 2→3 alone —
        // MIGRATION_3_4 exists precisely to rebuild the table with the right case. Validate
        // the pair at v4; the table/index/data assertions below are what 2→3 owns.
        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                4,
                true,
                MIGRATION_2_3,
                MIGRATION_3_4,
            )

        // Both tables were created.
        val expectedTables = setOf("tags", "tweet_tags")
        val foundTables = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('tags', 'tweet_tags')",
            ).use { cursor ->
                while (cursor.moveToNext()) foundTables += cursor.getString(0)
            }
        assertEquals(
            "Both tags and tweet_tags tables should exist after 2→3 migration",
            expectedTables,
            foundTables,
        )

        // tags schema: single 'name' column, TEXT NOT NULL, primary key.
        db.query("PRAGMA table_info(tags)").use { cursor ->
            val columns = mutableSetOf<String>()
            while (cursor.moveToNext()) columns += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            assertEquals(setOf("name"), columns)
        }

        // tweet_tags schema: tweetId + tagName columns.
        db.query("PRAGMA table_info(tweet_tags)").use { cursor ->
            val columns = mutableSetOf<String>()
            while (cursor.moveToNext()) columns += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            assertEquals(setOf("tweetId", "tagName"), columns)
        }

        // Both indexes are present.
        val expectedIndexes = setOf("index_tweet_tags_tweetId", "index_tweet_tags_tagName")
        val foundIndexes = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='tweet_tags'",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)
                    if (!name.startsWith("sqlite_autoindex_")) foundIndexes += name
                }
            }
        assertEquals(
            "Both tweet_tags indexes should exist after 2→3 migration",
            expectedIndexes,
            foundIndexes,
        )

        // End-to-end write: insert a tag and a tweet_tags cross-reference row.
        db.execSQL("INSERT INTO tags (name) VALUES ('android')")
        db.execSQL(
            "INSERT INTO tweet_tags (tweetId, tagName) VALUES ('tweet-1', 'android')",
        )
        db
            .query(
                "SELECT tweetId, tagName FROM tweet_tags WHERE tweetId = 'tweet-1'",
            ).use { cursor ->
                assertTrue("tweet_tags row should be queryable after 2→3 migration", cursor.moveToFirst())
                assertEquals("tweet-1", cursor.getString(0))
                assertEquals("android", cursor.getString(1))
            }

        db.close()
    }

    @Test
    fun migrate3To4_fixesTweetTagsFkCaseAndCreatesRedditPostsTable() {
        // Seed v3 with a tweetEntity + tag + tweet_tags cross-reference so that
        // the data-preservation leg of the migration is exercised.
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`) " +
                    "VALUES ('tweet-1', 'test tweet', '2024-06-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1)",
            )
            execSQL("INSERT INTO tags (name) VALUES ('kotlin')")
            execSQL(
                "INSERT INTO tweet_tags (tweetId, tagName) VALUES ('tweet-1', 'kotlin')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                4,
                true,
                MIGRATION_3_4,
            )

        // Pre-existing tweet_tags row survives the table rebuild.
        db
            .query(
                "SELECT tweetId, tagName FROM tweet_tags WHERE tweetId = 'tweet-1'",
            ).use { cursor ->
                assertTrue(
                    "tweet_tags row must survive the 3→4 table-rebuild migration",
                    cursor.moveToFirst(),
                )
                assertEquals("tweet-1", cursor.getString(0))
                assertEquals("kotlin", cursor.getString(1))
            }

        // tweet_tags now references 'tweetEntity' (mixed-case) — validate via
        // the sqlite_master DDL rather than just trusting MigrationTestHelper.
        db
            .query(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='tweet_tags'",
            ).use { cursor ->
                assertTrue("tweet_tags must be present in sqlite_master", cursor.moveToFirst())
                val ddl = cursor.getString(0)
                assertTrue(
                    "tweet_tags FK must reference 'tweetEntity' (mixed-case) after 3→4 migration; got: $ddl",
                    ddl.contains("REFERENCES `tweetEntity`"),
                )
            }

        // reddit_posts table was created with the expected 20 columns.
        db.query("PRAGMA table_info(reddit_posts)").use { cursor ->
            val columns = mutableSetOf<String>()
            while (cursor.moveToNext()) columns += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            val expectedColumns =
                setOf(
                    "id",
                    "name",
                    "title",
                    "selftext",
                    "author",
                    "subreddit",
                    "subreddit_prefixed",
                    "created_utc",
                    "url",
                    "permalink",
                    "thumbnail",
                    "num_comments",
                    "score",
                    "is_self",
                    "is_video",
                    "domain",
                    "link_flair_text",
                    "gilded",
                    "over_18",
                    "order",
                )
            assertEquals(
                "reddit_posts should have exactly the 20 schema columns after 3→4 migration",
                expectedColumns,
                columns,
            )
        }

        // reddit_posts author + subreddit indexes are present.
        val expectedRedditIndexes =
            setOf(
                "index_reddit_posts_author",
                "index_reddit_posts_subreddit",
            )
        val foundRedditIndexes = mutableSetOf<String>()
        db
            .query(
                // The TEXT primary key also yields an sqlite_autoindex_* entry; only the
                // declared indexes are under test.
                "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='reddit_posts' AND name NOT LIKE 'sqlite_%'",
            ).use { cursor ->
                while (cursor.moveToNext()) foundRedditIndexes += cursor.getString(0)
            }
        assertEquals(
            "Both reddit_posts indexes should exist after 3→4 migration",
            expectedRedditIndexes,
            foundRedditIndexes,
        )

        // tweet_tags indexes were recreated correctly.
        val expectedTagIndexes = setOf("index_tweet_tags_tweetId", "index_tweet_tags_tagName")
        val foundTagIndexes = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='tweet_tags'",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)
                    if (!name.startsWith("sqlite_autoindex_")) foundTagIndexes += name
                }
            }
        assertEquals(
            "Both tweet_tags indexes should be recreated after 3→4 migration",
            expectedTagIndexes,
            foundTagIndexes,
        )

        // End-to-end insert into reddit_posts works after migration.
        db.execSQL(
            "INSERT INTO reddit_posts " +
                "(id, name, title, selftext, author, subreddit, subreddit_prefixed, created_utc, " +
                "url, permalink, thumbnail, num_comments, score, is_self, is_video, domain, " +
                "link_flair_text, gilded, over_18, `order`) " +
                "VALUES ('post-1', 't3_post-1', 'Hello Reddit', 'body text', 'user1', " +
                "'androiddev', 'r/androiddev', 1700000000, 'https://example.com', " +
                "'/r/androiddev/post-1', NULL, 3, 7, 1, 0, 'self.androiddev', NULL, 0, 0, 1)",
        )
        db
            .query(
                "SELECT id, title FROM reddit_posts WHERE id = 'post-1'",
            ).use { cursor ->
                assertTrue("reddit_posts insert should succeed after 3→4 migration", cursor.moveToFirst())
                assertEquals("Hello Reddit", cursor.getString(1))
            }

        db.close()
    }

    @Test
    fun migrate4To5_createsDeletedBookmarksTable() {
        helper.createDatabase(TEST_DB, 4).apply { close() }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                5,
                true,
                MIGRATION_4_5,
            )

        db.query("SELECT count(*) FROM deleted_bookmarks").use { cursor ->
            assertTrue("deleted_bookmarks table missing after migration", cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        db.close()
    }

    @Test
    fun migrate5To6_compositePkAndDataSurvives() {
        // Create a v5 database and insert a row with the old single-column PK schema.
        helper.createDatabase(TEST_DB, 5).apply {
            execSQL(
                "INSERT INTO deleted_bookmarks (bookmarkId, source, deletedAt) VALUES ('abc123', 'twitter', 1000)",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                6,
                true,
                MIGRATION_5_6,
            )

        // Verify the row survived the migration.
        db.query("SELECT bookmarkId, source, deletedAt FROM deleted_bookmarks WHERE bookmarkId = 'abc123'").use { cursor ->
            assertTrue("Row should survive migration 5→6", cursor.moveToFirst())
            assertEquals("abc123", cursor.getString(0))
            assertEquals("twitter", cursor.getString(1))
            assertEquals(1000L, cursor.getLong(2))
        }

        db.close()
    }

    @Test
    fun migrate6To7_indexesOrderColumns() {
        helper.createDatabase(TEST_DB, 6).apply { close() }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                7,
                true,
                MIGRATION_6_7,
            )

        // Verify the two `order` indexes exist after migration. SQLite reports
        // indexes via the sqlite_master master table; index_tweetEntity_order
        // and index_reddit_posts_order must both be present so feed paging
        // sorts O(log n) instead of regressing to a full-table scan.
        val expectedIndexes = setOf("index_tweetEntity_order", "index_reddit_posts_order")
        val foundIndexes = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='index' AND name IN ('index_tweetEntity_order', 'index_reddit_posts_order')",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    foundIndexes += cursor.getString(0)
                }
            }
        assertEquals(
            "Both feed `order` indexes should exist after 6→7 migration",
            expectedIndexes,
            foundIndexes,
        )

        // Foreign-key integrity: turning on FK enforcement and running the
        // pragma check must report no violations after migrating into v7
        // (this validates that the migration did not orphan any rows from
        // earlier joins on tweet_tags/reddit_posts).
        db.execSQL("PRAGMA foreign_keys = ON")
        db.query("PRAGMA foreign_key_check").use { cursor ->
            assertTrue(
                "PRAGMA foreign_key_check should return no rows (no FK violations)",
                cursor.count == 0,
            )
        }

        db.close()
    }

    @Test
    fun migrate7To8_indexesPollIdsAndMediaKeysForeignKeys() {
        helper.createDatabase(TEST_DB, 7).apply { close() }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                8,
                true,
                MIGRATION_7_8,
            )

        val expected =
            setOf(
                "index_pollIds_tweetId",
                "index_mediaKeys_tweet_id",
            )
        val found = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='index' AND name IN ('index_pollIds_tweetId', 'index_mediaKeys_tweet_id')",
            ).use { cursor ->
                while (cursor.moveToNext()) found += cursor.getString(0)
            }
        assertEquals(
            "Both FK-column indexes should exist after 7→8 migration",
            expected,
            found,
        )

        db.close()
    }

    @Test
    fun migrate8To9_addsRedditTagCrossRefTable() {
        helper.createDatabase(TEST_DB, 8).apply { close() }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                9,
                true,
                MIGRATION_8_9,
            )

        // Table exists and has the expected shape.
        db.query("PRAGMA table_info(reddit_tag_crossref)").use { cursor ->
            val columns = mutableSetOf<String>()
            while (cursor.moveToNext()) columns += cursor.getString(1)
            assertEquals(setOf("postId", "tagName"), columns)
        }

        // Both indexes were created.
        val expected =
            setOf(
                "index_reddit_tag_crossref_postId",
                "index_reddit_tag_crossref_tagName",
            )
        val found = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='reddit_tag_crossref'",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val name = cursor.getString(0)
                    // Filter out the auto-generated PK index (`sqlite_autoindex_*`).
                    if (!name.startsWith("sqlite_autoindex_")) found += name
                }
            }
        assertEquals(
            "Both reddit_tag_crossref indexes should exist after 8→9",
            expected,
            found,
        )

        // Insert/select round-trip — proves the table is writable end-to-end.
        db.execSQL("INSERT INTO reddit_tag_crossref (postId, tagName) VALUES ('post-1', 'design')")
        db.query("SELECT postId, tagName FROM reddit_tag_crossref WHERE postId = 'post-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("post-1", cursor.getString(0))
            assertEquals("design", cursor.getString(1))
        }

        db.close()
    }

    @Test
    fun migrate9To10_addsPendingDeleteColumn() {
        // Seed v9 with a single tweetEntity row that pre-dates the new column.
        helper.createDatabase(TEST_DB, 9).apply {
            execSQL(
                """
                INSERT INTO tweetEntity
                    (id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`)
                VALUES
                    ('tweet-1', 'hi', '2026-05-21T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1)
                """.trimIndent(),
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                10,
                true,
                MIGRATION_9_10,
            )

        // Column exists with the correct affinity, NOT NULL constraint, and default 0.
        db.query("PRAGMA table_info(tweetEntity)").use { cursor ->
            val schema = mutableMapOf<String, Triple<String, Int, String?>>()
            val nameIdx = cursor.getColumnIndex("name")
            val typeIdx = cursor.getColumnIndex("type")
            val notNullIdx = cursor.getColumnIndex("notnull")
            val defaultIdx = cursor.getColumnIndex("dflt_value")
            while (cursor.moveToNext()) {
                schema[cursor.getString(nameIdx)] =
                    Triple(
                        cursor.getString(typeIdx),
                        cursor.getInt(notNullIdx),
                        cursor.getString(defaultIdx),
                    )
            }
            val pd = schema["pending_delete"]
            assertTrue("pending_delete column missing after 9→10 migration", pd != null)
            assertEquals("pending_delete must be INTEGER", "INTEGER", pd!!.first)
            assertEquals("pending_delete must be NOT NULL", 1, pd.second)
            assertEquals("pending_delete must default to 0", "0", pd.third)
        }

        // Seed row survives the migration with pending_delete defaulted to 0.
        db.query("SELECT pending_delete FROM tweetEntity WHERE id = 'tweet-1'").use { cursor ->
            assertTrue("Seed row missing after 9→10 migration", cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        db.close()
    }

    @Test
    fun migrate10To11_createsFtsTablesAndIndexesExistingRows() {
        // Seed v10 with one tweet and one reddit row whose text/title contain a
        // distinctive token. The migration must (a) create both FTS shadow
        // tables and (b) install the content-sync triggers so future INSERTs into
        // the parent tables flow through; the one-shot rebuild that makes the
        // pre-existing rows searchable is the open callback's job (exercised below).
        helper.createDatabase(TEST_DB, 10).apply {
            execSQL(
                """
                INSERT INTO tweetEntity
                    (id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`, pending_delete)
                VALUES
                    ('tweet-1', 'jetpack compose brutalist redesign', '2026-05-23T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0)
                """.trimIndent(),
            )
            execSQL(
                """
                INSERT INTO reddit_posts
                    (id, name, title, selftext, author, subreddit, subreddit_prefixed, created_utc, url, permalink, thumbnail, num_comments, score, is_self, is_video, domain, link_flair_text, gilded, over_18, `order`)
                VALUES
                    ('post-1', 't3_post-1', 'jetpack compose tips', 'thoughts on a brutalist UI', 'redditor', 'androiddev', 'r/androiddev', 1730000000, 'https://example.com', '/r/androiddev/post-1', NULL, 5, 12, 1, 0, 'self.androiddev', NULL, 0, 0, 1)
                """.trimIndent(),
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                11,
                true,
                MIGRATION_10_11,
            )

        // Both FTS virtual tables exist.
        val expectedTables = setOf("tweet_fts", "reddit_fts")
        val foundTables = mutableSetOf<String>()
        db
            .query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('tweet_fts', 'reddit_fts')",
            ).use { cursor ->
                while (cursor.moveToNext()) foundTables += cursor.getString(0)
            }
        assertEquals(
            "Both FTS shadow tables should exist after 10→11 migration",
            expectedTables,
            foundTables,
        )

        // The migration deliberately does NOT rebuild the shadow tables (an O(N)
        // re-tokenise inside the migration transaction); the open callback runs the
        // rebuild once per generation. Run that same statement here so the seeded rows
        // become searchable, which is the contract the callback relies on.
        db.execSQL("INSERT INTO tweet_fts(tweet_fts) VALUES('rebuild')")
        db.execSQL("INSERT INTO reddit_fts(reddit_fts) VALUES('rebuild')")

        // MATCH query against the seeded tweet row returns it.
        db
            .query(
                "SELECT t.id FROM tweetEntity t JOIN tweet_fts f ON t.rowid = f.rowid WHERE tweet_fts MATCH 'compose'",
            ).use { cursor ->
                assertTrue("Seeded tweet should match 'compose' after rebuild", cursor.moveToFirst())
                assertEquals("tweet-1", cursor.getString(0))
            }

        // MATCH against reddit_fts spans both title + selftext columns.
        db
            .query(
                "SELECT r.id FROM reddit_posts r JOIN reddit_fts f ON r.rowid = f.rowid WHERE reddit_fts MATCH 'brutalist'",
            ).use { cursor ->
                assertTrue("Seeded reddit row should match 'brutalist' in selftext", cursor.moveToFirst())
                assertEquals("post-1", cursor.getString(0))
            }

        // AFTER INSERT trigger keeps the FTS shadow live for new parent rows.
        db.execSQL(
            """
            INSERT INTO tweetEntity
                (id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`, pending_delete)
            VALUES
                ('tweet-2', 'fresh searchable content', '2026-05-23T01:00:00Z', 'u1', 'tweet-2', NULL, 'en', 0, 2, 0)
            """.trimIndent(),
        )
        db
            .query(
                "SELECT t.id FROM tweetEntity t JOIN tweet_fts f ON t.rowid = f.rowid WHERE tweet_fts MATCH 'searchable'",
            ).use { cursor ->
                assertTrue("AFTER INSERT trigger should propagate to tweet_fts", cursor.moveToFirst())
                assertEquals("tweet-2", cursor.getString(0))
            }

        db.close()
    }

    @Test
    fun migrate11To12_createsSyncProgressTable() {
        helper.createDatabase(TEST_DB, 11).apply { close() }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                12,
                true,
                MIGRATION_11_12,
            )

        // Table exists with the seven expected columns and the uid primary key.
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`sync_progress`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("Expected 7 columns on sync_progress", 7, columns.size)
        assertEquals("TEXT" to 1, columns["uid"])
        assertEquals("TEXT" to 0, columns["last_high_cursor_created_at"])
        assertEquals("TEXT" to 0, columns["last_high_cursor_tweet_id"])
        assertEquals("TEXT" to 0, columns["last_low_cursor_created_at"])
        assertEquals("TEXT" to 0, columns["last_low_cursor_tweet_id"])
        assertEquals("INTEGER" to 1, columns["total_batches_ingested"])
        assertEquals("INTEGER" to 1, columns["last_updated_at_ms"])

        // Empty on creation.
        db.query("SELECT COUNT(*) FROM sync_progress").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }

        // Round-trip insert + select with both null and non-null cursor values.
        db.execSQL(
            "INSERT INTO sync_progress " +
                "(uid, last_high_cursor_created_at, last_high_cursor_tweet_id, " +
                "last_low_cursor_created_at, last_low_cursor_tweet_id, " +
                "total_batches_ingested, last_updated_at_ms) " +
                "VALUES ('uid-test', '2026-05-24T15:00:00Z', 'tweet-123', " +
                "NULL, NULL, 5, 1700000000)",
        )
        db
            .query(
                "SELECT last_high_cursor_created_at, last_high_cursor_tweet_id, " +
                    "last_low_cursor_created_at, total_batches_ingested " +
                    "FROM sync_progress WHERE uid = 'uid-test'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("2026-05-24T15:00:00Z", cursor.getString(0))
                assertEquals("tweet-123", cursor.getString(1))
                assertTrue("low cursor should be NULL on the inserted row", cursor.isNull(2))
                assertEquals(5, cursor.getInt(3))
            }

        // Primary-key constraint: a second insert at the same uid replaces via
        // OnConflictStrategy.REPLACE in the DAO, but at the raw migration
        // level we expect an INSERT collision unless explicitly handled — keep
        // this assertion purely about column shape, not REPLACE semantics.
        assertNotNull(db)

        db.close()
    }

    @Test
    fun migrate12To13_addsRetrievedAtColumnAndCompositeIndex() {
        // Seed a v12 row so we can confirm the new column defaults to NULL for pre-existing rows.
        helper.createDatabase(TEST_DB, 12).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, lang, referenced, `order`, pending_delete) " +
                    "VALUES ('tweet-1', 'hello', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0)",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                13,
                true,
                MIGRATION_12_13,
            )

        // The retrieved_at column exists, is INTEGER, and is nullable (notNull = 0).
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`tweetEntity`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("retrieved_at should be a nullable INTEGER column", "INTEGER" to 0, columns["retrieved_at"])

        // Pre-existing rows get NULL retrieved_at (so they sort last under DESC).
        db.query("SELECT retrieved_at FROM tweetEntity WHERE id = 'tweet-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("retrieved_at must be NULL for rows that predate the column", cursor.isNull(0))
        }

        // The composite (retrieved_at, created_at) index exists under Room's generated name.
        val indexNames = mutableSetOf<String>()
        db.query("PRAGMA index_list(`tweetEntity`)").use { cursor ->
            while (cursor.moveToNext()) {
                indexNames += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
        }
        assertTrue(
            "Expected composite index index_tweetEntity_retrieved_at_created_at; found $indexNames",
            indexNames.contains("index_tweetEntity_retrieved_at_created_at"),
        )

        db.close()
    }

    @Test
    fun migrate13To14_addsConversationIdIndex() {
        // Seed a v13 row (the v13 shape already has retrieved_at + pending_delete).
        helper.createDatabase(TEST_DB, 13).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-1', 'hello', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0, NULL)",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                14,
                true,
                MIGRATION_13_14,
            )

        // The conversation_id index exists under Room's generated name (`index_<table>_<col>`).
        val indexNames = mutableSetOf<String>()
        db.query("PRAGMA index_list(`tweetEntity`)").use { cursor ->
            while (cursor.moveToNext()) {
                indexNames += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
        }
        assertTrue(
            "Expected index index_tweetEntity_conversation_id; found $indexNames",
            indexNames.contains("index_tweetEntity_conversation_id"),
        )

        // The pre-existing row survives the index-only migration.
        db.query("SELECT COUNT(*) FROM tweetEntity").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }

        db.close()
    }

    @Test
    fun migrate14To15_addsVideoVariantsColumnToTweetMedia() {
        // Seed a v14 tweetMedia row (with its parent tweetEntity for the FK) so we can
        // confirm the new column defaults to NULL for rows that predate it.
        helper.createDatabase(TEST_DB, 14).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-1', 'hi', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0, NULL)",
            )
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id) " +
                    "VALUES ('mk1', 'video', 'https://v/legacy.mp4', 12000, 720, 1280, 'https://img/p.jpg', NULL, 'tweet-1')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                15,
                true,
                MIGRATION_14_15,
            )

        // The video_variants column exists, is TEXT, and is nullable (notNull = 0).
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`tweetMedia`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("video_variants should be a nullable TEXT column", "TEXT" to 0, columns["video_variants"])

        // Pre-existing media row gets NULL video_variants (legacy rows repair via re-fetch).
        db.query("SELECT video_variants FROM tweetMedia WHERE media_key = 'mk1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("legacy media row's video_variants must be NULL", cursor.isNull(0))
        }

        // A JSON variants payload round-trips through the new column.
        db.execSQL(
            "INSERT INTO tweetMedia " +
                "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id, video_variants) " +
                "VALUES ('mk2', 'video', 'https://v/master.m3u8', 0, 0, 0, NULL, NULL, 'tweet-1', " +
                "'[{\"bit_rate\":0,\"content_type\":\"application/x-mpegURL\",\"url\":\"https://v/master.m3u8\"}]')",
        )
        db.query("SELECT video_variants FROM tweetMedia WHERE media_key = 'mk2'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(
                "video_variants JSON should round-trip through the new column",
                cursor.getString(0).contains("application/x-mpegURL"),
            )
        }

        db.close()
    }

    @Test
    fun migrate15To16_addsImageUrlColumnToTextAnnotations() {
        // Seed a v15 tweetTextEntityAnnotation row (with its parent tweetEntity for the FK)
        // so we can confirm the new column defaults to NULL for rows that predate it.
        helper.createDatabase(TEST_DB, 15).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-1', 'hi https://example.com', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0, NULL)",
            )
            execSQL(
                "INSERT INTO tweetTextEntityAnnotation " +
                    "(start, end, title, description, url, expanded_url, display_url, unwound_url, " +
                    "media_key, normalized_text, tweet_id, type) " +
                    "VALUES (0, 18, NULL, NULL, 'https://t.co/x', 'https://example.com/article', " +
                    "'example.com/article', NULL, NULL, NULL, 'tweet-1', 'urls')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                16,
                true,
                MIGRATION_15_16,
            )

        // The image_url column exists, is TEXT, and is nullable (notNull = 0).
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`tweetTextEntityAnnotation`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("image_url should be a nullable TEXT column", "TEXT" to 0, columns["image_url"])

        // Pre-existing annotation row gets NULL image_url (legacy rows render URL-only).
        db.query("SELECT image_url FROM tweetTextEntityAnnotation WHERE tweet_id = 'tweet-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("legacy annotation row's image_url must be NULL", cursor.isNull(0))
        }

        // A freshly-enriched annotation round-trips title + image through the new column.
        db.execSQL(
            "INSERT INTO tweetTextEntityAnnotation " +
                "(start, end, title, description, url, expanded_url, display_url, unwound_url, " +
                "media_key, normalized_text, tweet_id, type, image_url) " +
                "VALUES (0, 18, 'Brutalist Web', 'A guide', 'https://t.co/y', 'https://example.com/b', " +
                "'example.com/b', NULL, NULL, NULL, 'tweet-1', 'urls', 'https://cdn.example.com/og.jpg')",
        )
        db.query("SELECT title, image_url FROM tweetTextEntityAnnotation WHERE expanded_url = 'https://example.com/b'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Brutalist Web", cursor.getString(0))
            assertEquals("https://cdn.example.com/og.jpg", cursor.getString(1))
        }

        db.close()
    }

    @Test
    fun migrate16To17_addsTweetIdColumnAndIndexToReferencedTweets() {
        // Seed a v16 tweetReferencedTweets row (FK-free table) so we can confirm the
        // new tweet_id column defaults to '' for rows that predate it.
        helper.createDatabase(TEST_DB, 16).apply {
            execSQL(
                "INSERT INTO tweetReferencedTweets (type, id) VALUES ('quoted', 'quoted-1')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                17,
                true,
                MIGRATION_16_17,
            )

        // The tweet_id column exists, is TEXT, and is NOT NULL.
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`tweetReferencedTweets`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("tweet_id should be a NOT NULL TEXT column", "TEXT" to 1, columns["tweet_id"])

        // Pre-existing reference row survives; tweet_id defaults to '' (an orphan
        // reference that resolves to no quoted body — the "unavailable" state).
        db.query("SELECT type, id, tweet_id FROM tweetReferencedTweets WHERE id = 'quoted-1'").use { cursor ->
            assertTrue("legacy reference row must survive 16→17 migration", cursor.moveToFirst())
            assertEquals("quoted", cursor.getString(0))
            assertEquals("quoted-1", cursor.getString(1))
            assertEquals("legacy tweet_id must default to ''", "", cursor.getString(2))
        }

        // The junction index exists under Room's generated name (`index_<table>_<col>`).
        val indexNames = mutableSetOf<String>()
        db.query("PRAGMA index_list(`tweetReferencedTweets`)").use { cursor ->
            while (cursor.moveToNext()) {
                indexNames += cursor.getString(cursor.getColumnIndexOrThrow("name"))
            }
        }
        assertTrue(
            "Expected index index_tweetReferencedTweets_tweet_id; found $indexNames",
            indexNames.contains("index_tweetReferencedTweets_tweet_id"),
        )

        // A freshly-inserted reference row round-trips its parent tweet_id.
        db.execSQL(
            "INSERT INTO tweetReferencedTweets (type, id, tweet_id) VALUES ('quoted', 'quoted-2', 'parent-1')",
        )
        db.query("SELECT tweet_id FROM tweetReferencedTweets WHERE id = 'quoted-2'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("parent-1", cursor.getString(0))
        }

        db.close()
    }

    @Test
    fun migrate17To18_backfillsNullTweetIdFromMediaKeysJunction() {
        // Reproduce the defect on a v17 database: media rows persisted with a NULL tweet_id
        // (the assembly bug), while the mediaKeys junction still holds the correct mapping.
        helper.createDatabase(TEST_DB, 17).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-1', 'hi', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0, NULL)",
            )
            // Broken row: tweet_id NULL, but a junction entry maps its media_key → tweet-1.
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id) " +
                    "VALUES ('mk-null', 'photo', 'https://img/a.jpg', 0, 0, 0, NULL, NULL, NULL)",
            )
            execSQL("INSERT INTO mediaKeys (tweet_id, media_key) VALUES ('tweet-1', 'mk-null')")
            // Orphan row: tweet_id NULL and NO junction entry — nothing on-device to repair from.
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id) " +
                    "VALUES ('mk-orphan', 'photo', 'https://img/b.jpg', 0, 0, 0, NULL, NULL, NULL)",
            )
            // Control row: already correct — the `WHERE tweet_id IS NULL` guard must skip it.
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id) " +
                    "VALUES ('mk-ok', 'photo', 'https://img/c.jpg', 0, 0, 0, NULL, NULL, 'tweet-1')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                18,
                true,
                MIGRATION_17_18,
            )

        // Broken row is repaired from the junction.
        db.query("SELECT tweet_id FROM tweetMedia WHERE media_key = 'mk-null'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("mk-null must be backfilled from mediaKeys", "tweet-1", cursor.getString(0))
        }

        // Orphan row (no junction mapping) stays NULL — benign; repaired later via media re-fetch.
        db.query("SELECT tweet_id FROM tweetMedia WHERE media_key = 'mk-orphan'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue("mk-orphan has no junction row, so tweet_id must remain NULL", cursor.isNull(0))
        }

        // Control row is untouched by the IS NULL guard.
        db.query("SELECT tweet_id FROM tweetMedia WHERE media_key = 'mk-ok'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("tweet-1", cursor.getString(0))
        }

        // No media row that HAS a junction mapping is left NULL after the migration.
        db
            .query(
                "SELECT COUNT(*) FROM tweetMedia m WHERE m.tweet_id IS NULL " +
                    "AND EXISTS (SELECT 1 FROM mediaKeys k WHERE k.media_key = m.media_key)",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("no repairable media row should remain NULL", 0, cursor.getInt(0))
            }

        db.close()
    }

    @Test
    fun migrate18To19_compositeKeyWipesMediaPreservesIncludesAndDropsMediaFk() {
        // Seed a v18 database: a parent tweet, two media rows + two junction rows (to be
        // WIPED), and one tweetIncludes row carrying a media_key (to be PRESERVED, FK dropped).
        helper.createDatabase(TEST_DB, 18).apply {
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-1', 'hi', '2024-01-01T00:00:00Z', 'u1', 'tweet-1', NULL, 'en', 0, 1, 0, NULL)",
            )
            execSQL(
                "INSERT INTO tweetEntity " +
                    "(id, text, created_at, author_id, conversation_id, in_reply_to_user_id, " +
                    "lang, referenced, `order`, pending_delete, retrieved_at) " +
                    "VALUES ('tweet-2', 'yo', '2024-01-02T00:00:00Z', 'u1', 'tweet-2', NULL, 'en', 0, 2, 0, NULL)",
            )
            // Media + junction rows that the wipe must discard.
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id, video_variants) " +
                    "VALUES ('mk1', 'photo', 'https://img/1.jpg', 0, 0, 0, NULL, NULL, 'tweet-1', NULL)",
            )
            execSQL(
                "INSERT INTO tweetMedia " +
                    "(media_key, type, url, duration_ms, height, width, preview_image_url, alt_text, tweet_id, video_variants) " +
                    "VALUES ('mk2', 'photo', 'https://img/2.jpg', 0, 0, 0, NULL, NULL, 'tweet-2', NULL)",
            )
            execSQL("INSERT INTO mediaKeys (tweet_id, media_key) VALUES ('tweet-1', 'mk1')")
            execSQL("INSERT INTO mediaKeys (tweet_id, media_key) VALUES ('tweet-2', 'mk2')")
            // tweetIncludes row to be preserved (its media_key references mk1 under the v18 FK).
            execSQL(
                "INSERT INTO tweetIncludes (tweet_id, twitter_user, referenced_tweet_id, media_key) " +
                    "VALUES ('tweet-1', NULL, NULL, 'mk1')",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                19,
                true,
                MIGRATION_18_19,
            )

        // Media tables are WIPED (their corrupt single-attribution rows are unrecoverable).
        db.query("SELECT COUNT(*) FROM tweetMedia").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("tweetMedia must be wiped by 18→19", 0, cursor.getInt(0))
        }
        db.query("SELECT COUNT(*) FROM mediaKeys").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("mediaKeys must be wiped by 18→19", 0, cursor.getInt(0))
        }

        // tweetIncludes rows are PRESERVED (only the FK is dropped, not the data).
        db.query("SELECT tweet_id, media_key FROM tweetIncludes").use { cursor ->
            assertTrue("the tweetIncludes row must survive 18→19", cursor.moveToFirst())
            assertEquals("tweet-1", cursor.getString(0))
            assertEquals("mk1", cursor.getString(1))
            assertFalse("exactly one tweetIncludes row expected", cursor.moveToNext())
        }

        // tweetMedia PK is the composite (tweet_id, media_key); tweet_id is NOT NULL.
        val pkPos = mutableMapOf<String, Int>()
        val notNull = mutableMapOf<String, Int>()
        db.query("PRAGMA table_info(`tweetMedia`)").use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            val nnIdx = cursor.getColumnIndexOrThrow("notnull")
            val pkIdx = cursor.getColumnIndexOrThrow("pk")
            while (cursor.moveToNext()) {
                val name = cursor.getString(nameIdx)
                pkPos[name] = cursor.getInt(pkIdx)
                notNull[name] = cursor.getInt(nnIdx)
            }
        }
        assertEquals("tweet_id must be PK position 1", 1, pkPos["tweet_id"])
        assertEquals("media_key must be PK position 2", 2, pkPos["media_key"])
        assertEquals("tweet_id must be NOT NULL", 1, notNull["tweet_id"])

        // mediaKeys mirrors the same composite PK.
        val mkPkPos = mutableMapOf<String, Int>()
        db.query("PRAGMA table_info(`mediaKeys`)").use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            val pkIdx = cursor.getColumnIndexOrThrow("pk")
            while (cursor.moveToNext()) mkPkPos[cursor.getString(nameIdx)] = cursor.getInt(pkIdx)
        }
        assertEquals("mediaKeys tweet_id must be PK position 1", 1, mkPkPos["tweet_id"])
        assertEquals("mediaKeys media_key must be PK position 2", 2, mkPkPos["media_key"])

        // tweetIncludes no longer carries a FK to tweetMedia (only twitterUser + tweetEntity).
        val fkTargets = mutableSetOf<String>()
        db.query("PRAGMA foreign_key_list(`tweetIncludes`)").use { cursor ->
            val tableIdx = cursor.getColumnIndexOrThrow("table")
            while (cursor.moveToNext()) fkTargets += cursor.getString(tableIdx)
        }
        assertFalse(
            "the tweetIncludes → tweetMedia FK must be dropped; found targets $fkTargets",
            fkTargets.contains("tweetMedia"),
        )

        // The tweet_id index survives on the recreated tweetMedia.
        val indexNames = mutableSetOf<String>()
        db.query("PRAGMA index_list(`tweetMedia`)").use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) indexNames += cursor.getString(nameIdx)
        }
        assertTrue(
            "index_tweetMedia_tweet_id must exist after 18→19; found $indexNames",
            indexNames.contains("index_tweetMedia_tweet_id"),
        )

        // Composite-key round-trip: the SAME media_key attaches to two different tweets...
        db.execSQL(
            "INSERT INTO tweetMedia (media_key, type, url, duration_ms, height, width, " +
                "preview_image_url, alt_text, tweet_id, video_variants) " +
                "VALUES ('mk-shared', 'photo', NULL, 0, 0, 0, NULL, NULL, 'tweet-1', NULL)",
        )
        db.execSQL(
            "INSERT INTO tweetMedia (media_key, type, url, duration_ms, height, width, " +
                "preview_image_url, alt_text, tweet_id, video_variants) " +
                "VALUES ('mk-shared', 'photo', NULL, 0, 0, 0, NULL, NULL, 'tweet-2', NULL)",
        )
        db.query("SELECT COUNT(*) FROM tweetMedia WHERE media_key = 'mk-shared'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("a shared media_key must attach to both tweets under the composite PK", 2, cursor.getInt(0))
        }
        // ...but the same (tweet_id, media_key) pair is rejected.
        var pkCollision = false
        try {
            db.execSQL(
                "INSERT INTO tweetMedia (media_key, type, url, duration_ms, height, width, " +
                    "preview_image_url, alt_text, tweet_id, video_variants) " +
                    "VALUES ('mk-shared', 'photo', NULL, 0, 0, 0, NULL, NULL, 'tweet-1', NULL)",
            )
        } catch (e: Exception) {
            pkCollision = true
        }
        assertTrue("a duplicate (tweet_id, media_key) must violate the composite PK", pkCollision)

        db.close()
    }

    @Test
    fun migrate19To20_addsIncrementalWatermarkColumnToSyncProgress() {
        // Seed a v19 sync_progress row so we can confirm the new watermark column defaults to NULL
        // for rows that predate it ("seed the watermark from the corpus head on the next sync").
        helper.createDatabase(TEST_DB, 19).apply {
            execSQL(
                "INSERT INTO sync_progress " +
                    "(uid, last_high_cursor_created_at, last_high_cursor_tweet_id, " +
                    "last_low_cursor_created_at, last_low_cursor_tweet_id, " +
                    "total_batches_ingested, last_updated_at_ms) " +
                    "VALUES ('uid-test', '2026-06-01T00:00:00Z', 'tw-high', " +
                    "'2026-05-01T00:00:00Z', 'tw-low', 9, 1700000000)",
            )
            close()
        }

        val db =
            helper.runMigrationsAndValidate(
                TEST_DB,
                20,
                true,
                MIGRATION_19_20,
            )

        // sync_progress now has 8 columns; the new one is a nullable INTEGER, the rest unchanged.
        val columns = mutableMapOf<String, Pair<String, Int>>() // name → (type, notNull)
        db.query("PRAGMA table_info(`sync_progress`)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(cursor.getColumnIndexOrThrow("name"))
                val type = cursor.getString(cursor.getColumnIndexOrThrow("type"))
                val notNull = cursor.getInt(cursor.getColumnIndexOrThrow("notnull"))
                columns[name] = type to notNull
            }
        }
        assertEquals("Expected 8 columns on sync_progress after 19→20", 8, columns.size)
        assertEquals(
            "last_incremental_retrieved_at_ms should be a nullable INTEGER column",
            "INTEGER" to 0,
            columns["last_incremental_retrieved_at_ms"],
        )
        // Pre-existing columns are untouched.
        assertEquals("TEXT" to 1, columns["uid"])
        assertEquals("INTEGER" to 1, columns["total_batches_ingested"])
        assertEquals("INTEGER" to 1, columns["last_updated_at_ms"])

        // The seeded v19 row survives, with the new watermark column NULL.
        db
            .query(
                "SELECT last_low_cursor_created_at, total_batches_ingested, last_incremental_retrieved_at_ms " +
                    "FROM sync_progress WHERE uid = 'uid-test'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("2026-05-01T00:00:00Z", cursor.getString(0))
                assertEquals(9, cursor.getInt(1))
                assertTrue("legacy sync_progress row's watermark must be NULL", cursor.isNull(2))
            }

        // A fresh checkpoint round-trips a non-null watermark through the new column.
        db.execSQL(
            "INSERT INTO sync_progress " +
                "(uid, last_high_cursor_created_at, last_high_cursor_tweet_id, " +
                "last_low_cursor_created_at, last_low_cursor_tweet_id, " +
                "total_batches_ingested, last_updated_at_ms, last_incremental_retrieved_at_ms) " +
                "VALUES ('uid-2', NULL, NULL, NULL, NULL, 0, 1700000001, 1699999999000)",
        )
        db.query("SELECT last_incremental_retrieved_at_ms FROM sync_progress WHERE uid = 'uid-2'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1699999999000L, cursor.getLong(0))
        }

        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test"
    }
}

/**
 * Room's Support driver accepts an open request only when the requested path's last
 * `/`-segment equals the open helper's `databaseName`. Robolectric on Windows hands Room a
 * backslash path, so that comparison never matches and every `createDatabase` throws.
 * Reporting the absolute database path as the helper's name makes the equality hold on
 * every host; the framework helper underneath still opens the plain-named file.
 */
private class AbsolutePathNamedOpenHelperFactory(
    private val context: Context,
) : SupportSQLiteOpenHelper.Factory {
    private val delegate = FrameworkSQLiteOpenHelperFactory()

    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val inner = delegate.create(configuration)
        val absolute = configuration.name?.let { context.getDatabasePath(it).absolutePath }
        return object : SupportSQLiteOpenHelper by inner {
            override val databaseName: String?
                get() = absolute ?: inner.databaseName
        }
    }
}
