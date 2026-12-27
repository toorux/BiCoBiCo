package ink.tooru.bicobico.ui

import ink.tooru.bicobico.data.Account
import ink.tooru.bicobico.data.RemoteSearchRepository
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ink.tooru.bicobico.content.readable
import ink.tooru.bicobico.data.SearchRepository
import ink.tooru.bicobico.data.PageIndex
import ink.tooru.bicobico.domain.model.SearchHit
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class SearchViewModel(
    private val repository: SearchRepository,
    private val dispatcher: kotlinx.coroutines.CoroutineDispatcher = kotlinx.coroutines.Dispatchers.Main.immediate
) : ViewModel() {
    companion object {
        fun factory(account: Account) = viewModelFactory {
            initializer { SearchViewModel(RemoteSearchRepository(account)) }
        }
    }
    private val results = MutableStateFlow(SearchUiState())
    val state = results.asStateFlow()
    private var page = 1
    private val pageIndex = PageIndex<SearchHit,String> { it.key }
    private var job: Job? = null

    var firstIndex = 0
    var firstOffset = 0

    fun handle(event: SearchEvent) {
        when (event) {
            is SearchEvent.Submit -> {
                if (state.value.submission == event) return
                firstIndex = 0
                firstOffset = 0
                page = 1
                results.value = SearchUiState(submission = event)
            }
            SearchEvent.Refresh -> page = 1
            SearchEvent.More -> if (state.value.more && !state.value.loading && state.value.error.isBlank()) page++ else return
            SearchEvent.Retry -> Unit
        }
        val query = state.value.submission ?: return
        job?.cancel()
        val request = page
        results.value = state.value.copy(loading = true,error = "",page = request)
        job = viewModelScope.launch(dispatcher) {
            try {
                val response = repository.lookup(query.term,query.kind,request,query.order)
                val items = if (request == 1) response.entries else pageIndex.append(state.value.entries,response.entries)
                results.value = SearchUiState(items,response.more,false,page = request,submission = query)
            } catch (e: Exception) {
                results.value = state.value.copy(loading = false,error = e.readable())
            }
        }
    }
}
