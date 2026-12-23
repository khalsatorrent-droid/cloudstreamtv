package com.lagradost.cloudstream3.ui.search

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.APIHolder.apis
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKeys
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.utils.amapLimited
import com.lagradost.cloudstream3.mvvm.Resource
import com.lagradost.cloudstream3.mvvm.launchSafe
import com.lagradost.cloudstream3.ui.APIRepository
import com.lagradost.cloudstream3.ui.home.HomeViewModel
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import com.lagradost.cloudstream3.utils.DataStoreHelper.currentAccount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


data class ExpandableSearchList(
    var list: List<SearchResponse>, var currentPage: Int, var hasNext: Boolean,
) {
    /** These results with one more page. A page that brings nothing new is the last one */
    internal fun withPage(
        items: List<SearchResponse>, page: Int, pageHasNext: Boolean
    ): ExpandableSearchList {
        // Never two items with the same url, that makes the recyclerview misbehave
        val merged = (list + items).distinctBy { it.url }
        return ExpandableSearchList(merged, page, pageHasNext && merged.size > list.size)
    }
}

const val SEARCH_HISTORY_KEY = "search_history"

/** Searching every installed extension at once starves the ui on tv sticks */
private const val MAX_CONCURRENT_SEARCHES = 10

class SearchViewModel : ViewModel() {
    private val _searchResponse: MutableLiveData<Resource<ExpandableSearchList>> =
        MutableLiveData()
    val searchResponse: LiveData<Resource<ExpandableSearchList>> get() = _searchResponse

    private val _currentSearch: MutableLiveData<Map<String, ExpandableSearchList>> =
        MutableLiveData()
    val currentSearch: LiveData<Map<String, ExpandableSearchList>> get() = _currentSearch

    private val _currentHistory: MutableLiveData<List<SearchHistoryItem>> = MutableLiveData()
    val currentHistory: LiveData<List<SearchHistoryItem>> get() = _currentHistory

    private val _searchSuggestions: MutableLiveData<List<String>> = MutableLiveData()
    val searchSuggestions: LiveData<List<String>> get() = _searchSuggestions

    private var suggestionJob: Job? = null

    private var repos = apis.withLock { apis.map { APIRepository(it) } }

    fun clearSearch() {
        _searchResponse.postValue(Resource.Success(ExpandableSearchList(emptyList(), 0, false)))
        _currentSearch.postValue(emptyMap())
        synchronized(expandableSearches) { expandableSearches.clear() }
    }

    var lastQuery: String? = null

    /** Save which providers can searched again and which search result page they are on.
     * Maps provider name to search list.
     * Up to [MAX_CONCURRENT_SEARCHES] threads add to it, only use it inside synchronized.
     * @see [HomeViewModel.expandable] */
    private val expandableSearches: MutableMap<String, ExpandableSearchList> = mutableMapOf()

    /**
     * The results as they are now, for the ui. It got the map itself before, and reading that
     * on the main thread while an extension answered crashed the app.
     */
    private fun searchSnapshot(): Map<String, ExpandableSearchList> =
        synchronized(expandableSearches) { LinkedHashMap(expandableSearches) }

    @Volatile
    private var currentSearchIndex = 0
    private var onGoingSearch: Job? = null

    fun reloadRepos() {
        repos = apis.withLock { apis.map { APIRepository(it) } }
    }

    fun searchAndCancel(
        query: String,
        providersActive: Set<String> = setOf(),
        ignoreSettings: Boolean = false,
        isQuickSearch: Boolean = false,
    ) {
        currentSearchIndex++
        onGoingSearch?.cancel()
        onGoingSearch = search(query, providersActive, ignoreSettings, isQuickSearch)
    }

    fun updateHistory() = ioSafe {
        val items = getKeys("$currentAccount/$SEARCH_HISTORY_KEY")?.mapNotNull {
            getKey<SearchHistoryItem>(it)
        }?.sortedByDescending { it.searchedAt } ?: emptyList()
        _currentHistory.postValue(items)
    }

    /**
     * Fetches search suggestions with debouncing.
     * Waits 300ms before making the API call to avoid too many requests.
     * 
     * @param query The search query to get suggestions for
     */
    fun fetchSuggestions(query: String) {
        suggestionJob?.cancel()
        
        if (query.isBlank() || query.length < 2) {
            _searchSuggestions.postValue(emptyList())
            return
        }
        
        suggestionJob = ioSafe {
            delay(300) // Debounce
            val suggestions = SearchSuggestionApi.getSuggestions(query)
            _searchSuggestions.postValue(suggestions)
        }
    }

    /**
     * Clears the current search suggestions.
     */
    fun clearSuggestions() {
        suggestionJob?.cancel()
        _searchSuggestions.postValue(emptyList())
    }

    private val lock: MutableSet<String> = mutableSetOf()

    // ExpandableHomepageList because the home adapter is reused in the search fragment
    suspend fun expandAndReturn(name: String): HomeViewModel.ExpandableHomepageList? {
        val query = lastQuery ?: return null
        val searchIndex = currentSearchIndex
        val repo = repos.find { it.name == name } ?: return null
        synchronized(lock) {
            if (!lock.add(name)) return null
        }

        try {
            val current = synchronized(expandableSearches) { expandableSearches[name] } ?: return null
            if (current.hasNext) {
                val nextPage = current.currentPage + 1
                val next = repo.search(query, nextPage)
                synchronized(expandableSearches) {
                    // Something else was searched meanwhile, these are results of the old search
                    if (searchIndex != currentSearchIndex) return null
                    expandableSearches[name] = if (next is Resource.Success) {
                        current.withPage(next.value.items, nextPage, next.value.hasNext)
                    } else {
                        current.copy(hasNext = false)
                    }
                }

                val results = searchSnapshot()
                _searchResponse.postValue(Resource.Success(bundleSearch(results)))
                _currentSearch.postValue(results)
            }

            val item = synchronized(expandableSearches) { expandableSearches[name] } ?: return null
            return HomeViewModel.ExpandableHomepageList(
                HomePageList(name, item.list),
                item.currentPage,
                item.hasNext
            )
        } finally {
            // Also when the request is cancelled, else this row can never load more again
            synchronized(lock) { lock -= name }
        }
    }

    private fun bundleSearch(lists: Map<String, ExpandableSearchList>): ExpandableSearchList {
        if (lists.size == 1) {
            return lists.values.first()
        }

        val list = ArrayList<SearchResponse>()
        val nestedList =
            lists.map { it.value.list }

        // I do it this way to move the relevant search results to the top
        var index = 0
        while (true) {
            var added = 0
            for (sublist in nestedList) {
                if (sublist.size > index) {
                    list.add(sublist[index])
                    added++
                }
            }
            if (added == 0) break
            index++
        }

        return ExpandableSearchList(list, 1, false)
    }

    private fun search(
        query: String,
        providersActive: Set<String>,
        ignoreSettings: Boolean = false,
        isQuickSearch: Boolean = false,
    ) =
        viewModelScope.launchSafe {
            val currentIndex = currentSearchIndex
            if (query.length <= 1) {
                clearSearch()
                return@launchSafe
            }

            if (!isQuickSearch) {
                val key = query.hashCode().toString()
                setKey(
                    "$currentAccount/$SEARCH_HISTORY_KEY",
                    key,
                    SearchHistoryItem(
                        searchedAt = System.currentTimeMillis(),
                        searchText = query,
                        type = emptyList(), // TODO implement tv type
                        key = key,
                    )
                )
            }

            _searchResponse.postValue(Resource.Loading())
            _currentSearch.postValue(emptyMap())
            synchronized(expandableSearches) { expandableSearches.clear() }

            lastQuery = query

            withContext(Dispatchers.IO) { // This interrupts UI otherwise
                repos.filter { a ->
                    (ignoreSettings || (providersActive.isEmpty() || providersActive.contains(a.name))) && (!isQuickSearch || a.hasQuickSearch)
                }.amapLimited(MAX_CONCURRENT_SEARCHES) { a -> // Parallel
                    // Skip the request if a newer search started while this one was queued
                    if (currentSearchIndex != currentIndex) return@amapLimited
                    val search = if (isQuickSearch) a.quickSearch(query) else a.search(query, 1)
                    synchronized(expandableSearches) {
                        if (currentSearchIndex != currentIndex) return@amapLimited
                        if (search is Resource.Success) {
                            val searchValue = search.value
                            expandableSearches[a.name] =
                                ExpandableSearchList(searchValue.items, 1, searchValue.hasNext)
                        }
                        // Inside the lock, so an older state is never posted after a newer one
                        _currentSearch.postValue(LinkedHashMap(expandableSearches))
                    }
                }

                if (currentSearchIndex != currentIndex) return@withContext // this should prevent rewrite of existing data bug

                val results = searchSnapshot()
                _currentSearch.postValue(results)
                _searchResponse.postValue(Resource.Success(bundleSearch(results)))
            }
        }
}
