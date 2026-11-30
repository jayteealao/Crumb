package com.github.jayteealao.twitter.data

import com.github.jayteealao.twitter.models.TweetData
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read port for the thread screen: resolves one saved tweet and observes the other
 * saved tweets of its conversation. Keeps app screens off the [TweetDao] query surface.
 */
@Singleton
class ThreadRepository
    @Inject
    constructor(
        private val tweetDao: TweetDao,
    ) {
        suspend fun getTweet(id: String): TweetData? = tweetDao.getTweetById(id)

        fun observeConversation(conversationId: String): Flow<List<TweetData>> = tweetDao.tweetsByConversationId(conversationId)
    }
