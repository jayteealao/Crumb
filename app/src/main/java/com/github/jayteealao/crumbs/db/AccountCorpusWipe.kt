package com.github.jayteealao.crumbs.db

/**
 * The tables of the X bookmark corpus: everything the sync rebuilds from
 * Firestore for whichever account signs in next, plus its sync cursor.
 */
internal val TWITTER_CORPUS_TABLES =
    listOf(
        "tweetEntity",
        "twitterUser",
        "tweetMedia",
        "tweetIncludes",
        "tweetReferencedTweets",
        "tweetContextAnnotation",
        "tweetPublicMetrics",
        "tweetTextEntityAnnotation",
        "pollIds",
        "mediaKeys",
        "sync_progress",
    )

/**
 * Wipes the account's X bookmark corpus on sign-out, so a different account
 * signing in on the device never sees, searches or counts it.
 *
 * Data that exists only on this device and is not rebuilt from the server is
 * kept: the user's tag list, the Reddit bookmarks and their tags (Reddit is
 * signed in separately from Firebase) and local delete tombstones. Wiping them,
 * as clearAllTables() did, destroyed them for good on every sign-out. A tag's
 * assignments to X bookmarks go with those bookmarks (the foreign key cascades):
 * they belong to the account being signed out.
 */
fun AppDatabase.clearAccountCorpus() {
    runInTransaction {
        val db = openHelper.writableDatabase
        for (table in TWITTER_CORPUS_TABLES) db.execSQL("DELETE FROM `$table`")
        // tweet_fts is an external-content index over tweetEntity: rebuild it so it
        // matches the now-empty corpus.
        db.execSQL("INSERT INTO `tweet_fts`(`tweet_fts`) VALUES('rebuild')")
    }
}
