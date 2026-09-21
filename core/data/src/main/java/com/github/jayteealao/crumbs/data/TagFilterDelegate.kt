package com.github.jayteealao.crumbs.data

import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * The per-feed filter state and tag cache, in ONE place. Both bookmark ViewModels (Twitter
 * and Reddit) own an instance and expose its surface; each used to carry a verbatim copy of
 * this state machine, including the delta / dirty rules and the CAS race fix, and the copies
 * had already started to drift.
 *
 * - [filter]: the active type chip + selected tag set the paging feed and the count header
 *   key on.
 * - [tagsForItem]: id → tag names for every item whose tags have been loaded this session.
 * - [allTags]: the full tag vocabulary for the filter overlay and the tag editor.
 *
 * Every write to [tagsForItem] goes through `MutableStateFlow.update` (an atomic CAS) so two
 * concurrent loads cannot lose each other's entries.
 */
class TagFilterDelegate(
    private val tagRepository: TagRepository,
    private val scope: CoroutineScope,
) {
    private val _filter = MutableStateFlow(FilterState())
    val filter: StateFlow<FilterState> = _filter.asStateFlow()

    private val _tagsForItem = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val tagsForItem: StateFlow<Map<String, List<String>>> = _tagsForItem.asStateFlow()

    // Ids whose tags have already been loaded this session. A paging append re-runs
    // [loadTagsForItems] with the full accumulated snapshot, so this set lets us query
    // only the new (delta) ids instead of re-fetching everything on every append.
    // ConcurrentHashMap-backed so it is safe under any dispatcher.
    private val loadedIds: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    // Ids edited via [saveTags] since their last batch load. They are force-included in
    // the next delta so freshly-edited tags are re-queried even though they are "loaded".
    private val dirtyIds: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())

    private val _allTags = MutableStateFlow<List<String>>(emptyList())
    val allTags: StateFlow<List<String>> = _allTags.asStateFlow()

    fun onTypeChipToggled(typeId: String) {
        val next = runCatching { TypeFilter.valueOf(typeId.uppercase()) }.getOrDefault(TypeFilter.ALL)
        _filter.update { it.copy(type = next) }
    }

    fun onTagToggled(tag: String) {
        _filter.update {
            val tags = if (tag in it.selectedTags) it.selectedTags - tag else it.selectedTags + tag
            it.copy(selectedTags = tags.toPersistentSet())
        }
    }

    fun onTagsApplied(tags: Set<String>) {
        _filter.update { it.copy(selectedTags = tags.toPersistentSet()) }
    }

    fun clearTagFilter() {
        _filter.update { it.copy(selectedTags = persistentSetOf()) }
    }

    fun loadTagsForItem(id: String) {
        scope.launch {
            val tags = tagRepository.getTagsForTweet(id)
            _tagsForItem.update { it + (id to tags) }
        }
    }

    fun loadTagsForItems(ids: List<String>) {
        if (ids.isEmpty()) return
        // Query only ids not yet loaded, plus any edited (dirty) id whose chips would
        // otherwise stay stale. Empty delta → nothing changed → skip the query entirely.
        val delta = ids.filter { it !in loadedIds || it in dirtyIds }
        if (delta.isEmpty()) return
        scope.launch {
            val batch = tagRepository.getTagsForItems(delta)
            // The repository returns an explicit (possibly empty) entry for every delta
            // id, so this merge overwrites — clearing chips for ids whose tags were
            // removed while preserving entries for ids outside the delta.
            _tagsForItem.update { it + batch }
            loadedIds.addAll(delta)
            dirtyIds.removeAll(delta.toSet())
        }
    }

    fun loadAllTags() {
        scope.launch {
            _allTags.value = tagRepository.getAllTags()
        }
    }

    fun saveTags(
        id: String,
        tags: List<String>,
    ) {
        scope.launch {
            tagRepository.saveTags(id, tags)
            // Mark dirty so the next batch load re-queries this id — a pure delta load
            // would otherwise skip it as already-loaded and leave its chips stale.
            dirtyIds.add(id)
            loadTagsForItem(id)
            loadAllTags()
        }
    }
}
