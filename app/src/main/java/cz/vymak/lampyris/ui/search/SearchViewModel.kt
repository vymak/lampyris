package cz.vymak.lampyris.ui.search

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cz.vymak.lampyris.domain.AppSettings
import cz.vymak.lampyris.domain.ConnectionMode
import cz.vymak.lampyris.domain.RecentSearchRepository
import cz.vymak.lampyris.domain.SettingsRepository
import cz.vymak.lampyris.domain.ThemeMode
import cz.vymak.lampyris.i18n.AppTexts
import cz.vymak.lampyris.ui.common.ChangeGate
import cz.vymak.lampyris.ui.common.LoadState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Collator
import java.util.Locale

/**
 * The quick search: matches actions, screens and the records of [cache] as the user types, and searches transactions
 * on the server after a pause. The results are built on the compute dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val cache: SearchCache,
    private val recent: RecentSearchRepository,
    private val settingsRepository: SettingsRepository,
    aiReady: Flow<Boolean>,
    /** Whether the phone is in the dark mode (for [ThemeMode.SYSTEM]). */
    private val systemDark: () -> Boolean,
    /** Signs out and cleans up after the data source (AppContainer.signOut). */
    private val signOutSession: suspend () -> Unit,
    /** Outlives the screen: opening an item can close the search while the item is still being remembered. */
    private val applicationScope: CoroutineScope,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    /** Keeps the typed text when the process dies below an opened result. */
    private val savedState: SavedStateHandle? = null,
) : ViewModel() {

    private val _query = MutableStateFlow("")

    /** The text of the search field. */
    val query: StateFlow<String> = _query.asStateFlow()

    private val _message = MutableStateFlow<Throwable?>(null)

    /** One-shot error for a snackbar. */
    val message: StateFlow<Throwable?> = _message.asStateFlow()

    private val input = MutableStateFlow(
        SearchInput(entities = SearchEntityKind.entries.associateWith { LoadState.Loading }),
    )

    /** Counts the reloads: the texts may be in another language even when the records are the same. */
    private val reloads = MutableStateFlow(0)

    internal val results: StateFlow<SearchResults> = combine(
        input,
        settingsRepository.settings.catch { emit(AppSettings()) },
        aiReady.catch { emit(false) },
        reloads,
    ) { input, settings, ai, _ -> input to contextOf(settings, ai) }
        .mapLatest { (input, context) ->
            val collator = Collator.getInstance(Locale.forLanguageTag(AppTexts.language.tag))
            buildSearchResults(input, context, compareTitles = { a, b -> collator.compare(a, b) })
        }
        .flowOn(computeDispatcher)
        .stateIn(viewModelScope, SharingStarted.Eagerly, SearchResults())

    private var entityJob: Job? = null
    private var transactionJob: Job? = null
    private var signingOut = false

    /** Loads again when the cache was emptied (a write) while the screen is visible, else once when shown again. */
    internal val changeGate: ChangeGate = ChangeGate(viewModelScope, cache.dropped) {
        if (!signingOut) reload()
    }

    init {
        loadEntities()
        savedState?.get<String>(QUERY)?.let(::onQueryChange)
    }

    fun onQueryChange(text: String) {
        savedState?.set(QUERY, text)
        _query.value = text
        val trimmed = text.trim()
        if (trimmed == input.value.query) return
        input.update { it.copy(query = trimmed) }
        searchTransactions(debounce = true)
    }

    /** The screen is shown (again): the recent items may have changed. */
    fun onShown() {
        viewModelScope.launch {
            val items = quietly { recent.items() } ?: return@launch
            input.update { it.copy(recent = items) }
        }
    }

    /** Loads what could not be loaded. */
    fun retry() {
        loadEntities()
        if (input.value.transactions?.error != null) searchTransactions(debounce = false)
    }

    internal fun remember(option: SearchOption) {
        val item = option.recentItem() ?: return
        applicationScope.launch { quietly { recent.remember(item) } }
    }

    fun toggleHideAmounts() = persist {
        settingsRepository.setHideAmounts(!settingsRepository.settings.first().hideAmounts)
    }

    fun toggleTheme() = persist {
        val dark = isDark(settingsRepository.settings.first().themeMode)
        settingsRepository.setThemeMode(if (dark) ThemeMode.LIGHT else ThemeMode.DARK)
    }

    /** Forgets the server (or leaves the demo); AppRoot then shows onboarding by itself. */
    fun signOut() {
        if (signingOut) return
        signingOut = true
        persist {
            try {
                signOutSession()
            } finally {
                signingOut = false
            }
        }
    }

    fun onMessageShown() {
        _message.value = null
    }

    private fun reload() {
        reloads.update { it + 1 }
        loadEntities()
        searchTransactions(debounce = false)
    }

    private fun loadEntities() {
        entityJob?.cancel()
        entityJob = viewModelScope.launch {
            // Each kind on its own: a slow or failing one does not hold back the others.
            for (kind in SearchEntityKind.entries) launch { loadEntities(kind) }
        }
    }

    private suspend fun loadEntities(kind: SearchEntityKind) {
        fun show(state: LoadState<List<SearchEntity>>) = input.update { it.copy(entities = it.entities + (kind to state)) }
        if (input.value.entities[kind] is LoadState.Error) show(LoadState.Loading)
        try {
            show(LoadState.Success(cache.entities(kind)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed reload keeps the records that are already shown.
            if (input.value.entities[kind] !is LoadState.Success) show(LoadState.Error(e))
        }
    }

    /** Searches the current query; the search of an older one is dropped. */
    private fun searchTransactions(debounce: Boolean) {
        transactionJob?.cancel()
        fun show(search: TransactionSearch?) = input.update { it.copy(transactions = search) }
        val text = input.value.query
        if (!searchesTransactions(text)) {
            show(null)
            return
        }
        val shown = input.value.transactions
        // A reload after a write keeps the results until the new ones arrive.
        val silent = shown?.query == text && shown.page != null && !shown.loading
        if (!silent) show(TransactionSearch(query = text, page = shown?.page, loading = true))
        transactionJob = viewModelScope.launch {
            if (debounce) delay(SEARCH_DEBOUNCE_MS)
            try {
                show(TransactionSearch(query = text, page = cache.searchTransactions(text)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!silent) show(TransactionSearch(query = text, error = e))
            }
        }
    }

    private fun contextOf(settings: AppSettings, aiReady: Boolean) = SearchContext(
        aiReady = aiReady,
        server = settings.connectionMode == ConnectionMode.SERVER,
        hideAmounts = settings.hideAmounts,
        darkTheme = isDark(settings.themeMode),
    )

    private fun isDark(mode: ThemeMode): Boolean = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> systemDark()
    }

    /** The recent items are a convenience: without them the search still works. */
    private suspend fun <T> quietly(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun persist(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = e
            }
        }
    }

    internal companion object {
        const val QUERY = "query"
        const val SEARCH_DEBOUNCE_MS = 250L
    }
}
