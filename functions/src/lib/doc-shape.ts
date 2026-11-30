// The Firestore doc shape of a stored tweet, metrics and user: the raw X API
// snake_case payload, overlaid with the camelCase aliases the Android
// FirestoreModels read. Every writer builds the aliases here, so the two forms
// cannot drift apart between writers.

import { normalizeCreatedAt } from "./tweet-utils";

type Raw = Record<string, unknown>;

/** The raw tweet (without public_metrics, which has its own doc) plus its aliases. */
export function tweetDocFields(tweet: Raw): Raw {
  const { public_metrics: _metrics, ...raw } = tweet;
  return {
    ...raw,
    tweetId: tweet.id,
    authorId: tweet.author_id,
    // Normalised to canonical ISO-8601 for the reader and orderBy("createdAt");
    // the raw created_at above is left verbatim.
    createdAt: normalizeCreatedAt(tweet.created_at),
    conversationId: tweet.conversation_id,
    inReplyToUserId: tweet.in_reply_to_user_id,
  };
}

/** A tweet's public_metrics plus the aliases FirestoreMetrics reads. */
export function metricsDocFields(tweetId: string, pm: Raw): Raw {
  return {
    ...pm,
    tweetId,
    likeCount: pm.like_count,
    retweetCount: pm.retweet_count,
    replyCount: pm.reply_count,
    quoteCount: pm.quote_count,
    bookmarkCount: pm.bookmark_count,
    impressionCount: pm.impression_count,
  };
}

/** A user object plus the aliases FirestoreUser reads. */
export function userDocFields(user: Raw): Raw {
  const pm = (user.public_metrics as Raw | undefined) ?? {};
  return {
    ...user,
    userId: user.id,
    profileImageUrl: user.profile_image_url,
    verifiedType: user.verified_type,
    pinnedTweetId: user.pinned_tweet_id,
    createdAt: user.created_at,
    followersCount: pm.followers_count,
    followingCount: pm.following_count,
    tweetCount: pm.tweet_count,
    listedCount: pm.listed_count,
  };
}
