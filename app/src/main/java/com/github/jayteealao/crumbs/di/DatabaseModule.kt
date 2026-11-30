package com.github.jayteealao.crumbs.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.github.jayteealao.crumbs.data.DeletedBookmarkDao
import com.github.jayteealao.crumbs.data.SyncProgressDao
import com.github.jayteealao.crumbs.db.ALL_MIGRATIONS
import com.github.jayteealao.crumbs.db.AppDatabase
import com.github.jayteealao.crumbs.db.RedditFtsDao
import com.github.jayteealao.crumbs.db.TweetFtsDao
import com.github.jayteealao.reddit.data.RedditDao
import com.github.jayteealao.twitter.data.TweetDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@InstallIn(SingletonComponent::class)
@Module
class DatabaseModule {
    @Singleton
    @Provides
    fun provideAppDatabase(
        @ApplicationContext context: Context,
    ): AppDatabase =
        Room
            .databaseBuilder(
                context,
                AppDatabase::class.java,
                "AppDatabase",
            ).addMigrations(*ALL_MIGRATIONS)
            .fallbackToDestructiveMigration(false)
            .addCallback(FtsRebuildCallback(context))
            .build()

    @Singleton
    @Provides
    fun providesTweetDao(appDatabase: AppDatabase): TweetDao = appDatabase.tweetDao()

    @Singleton
    @Provides
    fun providesRedditDao(appDatabase: AppDatabase): RedditDao = appDatabase.redditDao()

    @Singleton
    @Provides
    fun providesDeletedBookmarkDao(appDatabase: AppDatabase): DeletedBookmarkDao = appDatabase.deletedBookmarkDao()

    @Singleton
    @Provides
    fun providesTweetFtsDao(appDatabase: AppDatabase): TweetFtsDao = appDatabase.tweetFtsDao()

    @Singleton
    @Provides
    fun providesRedditFtsDao(appDatabase: AppDatabase): RedditFtsDao = appDatabase.redditFtsDao()

    @Singleton
    @Provides
    fun providesSyncProgressDao(appDatabase: AppDatabase): SyncProgressDao = appDatabase.syncProgressDao()
}

/**
 * Post-open callback that rebuilds the FTS4 shadow tables once, after the database is first
 * opened on a device that has just been migrated through v10→v11.
 *
 * Why here and not inside MIGRATION_10_11:
 *   The FTS 'rebuild' command re-tokenizes every row in the parent table synchronously inside
 *   the migration transaction, holding the SQLite write lock for O(N) time. On large corpora
 *   (10 000+ bookmarks) this can block for seconds and risks a busy-timeout. Moving it to
 *   onOpen lets it run outside any migration transaction. It runs synchronously on whichever
 *   thread first opens the database (Room opens it off the main thread).
 *
 * Guard logic — a persisted one-shot flag, NOT a row-count comparison:
 *   `tweet_fts` / `reddit_fts` are EXTERNAL-CONTENT FTS4 tables (`content=…`). A non-MATCH
 *   `SELECT COUNT(*)` on such a table is answered from the CONTENT table, so it always equals
 *   the parent's row count and can never read 0 while the parent is non-empty — the old
 *   "FTS empty while parent non-empty" guard was therefore never true and migrated installs
 *   kept an empty index (search returned nothing for pre-upgrade bookmarks). The rebuild is
 *   now run unconditionally exactly once per install generation, stamped in SharedPreferences;
 *   on a fresh install both parents are empty and the rebuild is a no-op. Bump
 *   [FtsRebuildCallback.GENERATION] to force another one-time rebuild after a tokenizer/schema
 *   change.
 */
internal class FtsRebuildCallback(
    private val context: Context,
) : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_GENERATION, 0) >= GENERATION) return
        db.execSQL("INSERT INTO `tweet_fts`(`tweet_fts`) VALUES('rebuild')")
        db.execSQL("INSERT INTO `reddit_fts`(`reddit_fts`) VALUES('rebuild')")
        prefs.edit().putInt(KEY_GENERATION, GENERATION).apply()
    }

    companion object {
        const val PREFS = "fts_rebuild"
        const val KEY_GENERATION = "generation"

        /** Increment to force a one-time FTS rebuild on every install at next DB open. */
        const val GENERATION = 1
    }
}
