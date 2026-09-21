package com.github.jayteealao.reddit.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.github.jayteealao.crumbs.data.FilterState
import com.github.jayteealao.crumbs.data.RedditTags
import com.github.jayteealao.crumbs.data.TagFilterDelegate
import com.github.jayteealao.crumbs.data.TagRepository
import com.github.jayteealao.reddit.data.RedditPrefs
import com.github.jayteealao.reddit.data.RedditRepository
import com.github.jayteealao.reddit.models.RedditPostData
import com.github.jayteealao.reddit.services.RedditApiService
import com.github.jayteealao.reddit.services.RedditAuthClient
import com.skydoves.sandwich.message
import com.skydoves.sandwich.onError
import com.skydoves.sandwich.onSuccess
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * ViewModel for Reddit authentication and bookmarks
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RedditViewModel
    @Inject
    constructor(
        private val redditRepository: RedditRepository,
        private val redditAuthClient: RedditAuthClient,
        private val redditApiService: RedditApiService,
        private val redditPrefs: RedditPrefs,
        @RedditTags private val tagRepository: TagRepository,
    ) : ViewModel() {
        private val _isAccessTokenAvailable = MutableStateFlow(false)
        val isAccessTokenAvailable: StateFlow<Boolean> = _isAccessTokenAvailable

        private val _username = MutableStateFlow("")
        val username: StateFlow<String> = _username

        // Filter state + tag cache, shared with the Twitter feed's ViewModel via the
        // delegate so the two feeds cannot drift.
        private val tagFilter = TagFilterDelegate(tagRepository, viewModelScope)
        val filter: StateFlow<FilterState> = tagFilter.filter

        val pagingFlow: Flow<PagingData<RedditPostData>> =
            filter
                .flatMapLatest { state -> redditRepository.pagingPostsData(state) }
                .cachedIn(viewModelScope)

        /** id → tag names for every post whose tags have been loaded this session. */
        val tagsForItem: StateFlow<Map<String, List<String>>> = tagFilter.tagsForItem

        val allTags: StateFlow<List<String>> = tagFilter.allTags

        init {
            checkAccessToken()
            redditRepository.buildDatabase()
            loadAllTags()
        }

        /**
         * Check if we have a valid access token
         */
        private fun checkAccessToken() {
            viewModelScope.launch {
                val accessToken = redditPrefs.accessToken.first()
                _isAccessTokenAvailable.value = accessToken.isNotBlank()

                if (_isAccessTokenAvailable.value) {
                    fetchUsername()
                }
            }
        }

        /**
         * Get auth intent for Reddit OAuth
         */
        fun authIntent() = redditAuthClient.getAuthIntent()

        /**
         * Exchange authorization code for access token
         */
        fun getAccessToken(code: String) {
            viewModelScope.launch {
                val token = redditAuthClient.getAccessToken(code)
                if (token != null) {
                    _isAccessTokenAvailable.value = true
                    fetchUsername()
                    redditRepository.buildDatabase()
                }
            }
        }

        /**
         * Fetch current user's username
         */
        private fun fetchUsername() {
            viewModelScope.launch {
                val accessToken = redditPrefs.accessToken.first()

                if (accessToken.isNotBlank()) {
                    val result = redditApiService.getUser("Bearer $accessToken")
                    result
                        .onSuccess {
                            Timber.d("Reddit user: ${data.name}")
                            _username.value = data.name
                            viewModelScope.launch {
                                redditPrefs.saveUsername(data.name)
                            }
                        }.onError {
                            Timber.e("Failed to get Reddit user: ${message()}")
                        }
                }
            }
        }

        /**
         * Get paging flow for Reddit posts
         */
        fun pagingFlowData(): Flow<PagingData<RedditPostData>> = pagingFlow

        /**
         * Build/refresh database
         */
        fun buildDatabase() = redditRepository.buildDatabase()

        /**
         * Search posts
         */
        fun searchPosts(query: String): Flow<PagingData<RedditPostData>> = redditRepository.searchPosts(query)

        fun onTypeChipToggled(typeId: String) = tagFilter.onTypeChipToggled(typeId)

        fun onTagToggled(tag: String) = tagFilter.onTagToggled(tag)

        fun onTagsApplied(tags: Set<String>) = tagFilter.onTagsApplied(tags)

        fun clearTagFilter() = tagFilter.clearTagFilter()

        fun softDelete(id: String) {
            viewModelScope.launch { redditRepository.softDelete(id) }
        }

        fun undoDelete(id: String) {
            viewModelScope.launch { redditRepository.undoDelete(id) }
        }

        fun loadTagsForItem(id: String) = tagFilter.loadTagsForItem(id)

        fun loadTagsForItems(ids: List<String>) = tagFilter.loadTagsForItems(ids)

        fun loadAllTags() = tagFilter.loadAllTags()

        fun saveTags(
            id: String,
            tags: List<String>,
        ) = tagFilter.saveTags(id, tags)

        fun logout() {
            viewModelScope.launch {
                redditRepository.logout()
                _isAccessTokenAvailable.value = false
                _username.value = ""
            }
        }
    }
