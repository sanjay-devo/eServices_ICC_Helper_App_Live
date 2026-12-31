package com.icc.eserviceshelper.viewmodels

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.icc.eserviceshelper.models.Category
import com.icc.eserviceshelper.repository.CategoryCache
import com.icc.eserviceshelper.repository.FirebaseRepository
import com.icc.eserviceshelper.utils.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = FirebaseRepository()
    private val cache = CategoryCache(application)
    
    private val _searchQuery = MutableStateFlow("")
    private val _allCategories = MutableStateFlow<UiState<List<Category>>>(UiState.Loading)

    init {
        loadData()
    }

    fun loadData() {
        viewModelScope.launch {
            // 1. Show cached data instantly if available and non-empty
            val cachedData = cache.getCachedCategories()
            val hasValidCache = !cachedData.isNullOrEmpty()

            if (hasValidCache) {
                val visibleCategories = cachedData
                    .filter { it.isVisible }
                    .map { cat ->
                        val visibleItems = cat.items?.filterValues { it.isVisible }
                        cat.copy(items = visibleItems)
                    }
                if (visibleCategories.isNotEmpty()) {
                    _allCategories.value = UiState.Success(visibleCategories)
                    Log.d("MainViewModel", "Loaded ${visibleCategories.size} categories from local cache")
                }
            }

            // 2. Always fetch fresh categories from Firebase in background
            Log.d("MainViewModel", "Fetching fresh categories from Firebase...")
            repository.getCategoriesOnce()
                .onSuccess { (categories, version) ->
                    val visibleCategories = categories
                        .filter { it.isVisible }
                        .map { cat ->
                            val visibleItems = cat.items?.filterValues { it.isVisible }
                            cat.copy(items = visibleItems)
                        }
                    if (visibleCategories.isNotEmpty()) {
                        cache.saveCategories(visibleCategories, version)
                        _allCategories.value = UiState.Success(visibleCategories)
                        Log.d("MainViewModel", "Updated local cache and UI with ${visibleCategories.size} fresh categories from Firebase")
                    } else {
                        _allCategories.value = UiState.Error("No services found")
                    }
                }
                .onFailure { exception ->
                    Log.e("MainViewModel", "Failed to fetch categories from Firebase", exception)
                    if (_allCategories.value is UiState.Loading) {
                        _allCategories.value = UiState.Error(exception.message ?: "Connection failed")
                    }
                }
        }
    }

    // Filtered data computed on a background thread, maintaining UiState
    val filteredCategories = combine(_allCategories, _searchQuery) { state, query ->
        when (state) {
            is UiState.Success -> {
                val categories = state.data
                    .filter { it.isVisible }
                    .map { cat ->
                        val visibleItems = cat.items?.filterValues { it.isVisible }
                        cat.copy(items = visibleItems)
                    }
                val filtered = if (query.isBlank()) {
                    categories
                } else {
                    categories.filter { category ->
                        category.title.contains(query, ignoreCase = true) ||
                                category.items?.values?.any { item ->
                                    item.isVisible && (
                                        item.title.contains(query, ignoreCase = true) ||
                                        item.keywords?.any { it.contains(query, ignoreCase = true) } == true
                                    )
                                } == true
                    }
                }
                UiState.Success(filtered)
            }
            is UiState.Loading -> UiState.Loading
            is UiState.Error -> state
        }
    }.flowOn(Dispatchers.Default)
     .asLiveData()

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }
}
