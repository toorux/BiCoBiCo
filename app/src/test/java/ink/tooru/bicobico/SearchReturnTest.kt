package ink.tooru.bicobico.ui

import ink.tooru.bicobico.data.SearchRepository
import ink.tooru.bicobico.domain.model.*
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Test

class SearchReturnTest {
    @Test fun reopeningKeepsPagesAndPositionUntilNewSubmission() {
        val pages = mutableListOf<Int>()
        val repository = object : SearchRepository {
            override suspend fun lookup(term: String, kind: SearchKind, page: Int, order: String): Results {
                pages += page
                return Results(listOf(SearchHit(null, mid = page.toLong())), more = true)
            }
        }
        val vm = SearchViewModel(repository, Dispatchers.Unconfined)
        val search = SearchEvent.Submit("video", SearchKind.VIDEO, "click", 1)
        vm.handle(search)
        vm.handle(SearchEvent.More)
        vm.firstIndex = 1
        vm.firstOffset = 32
        vm.handle(search.copy())
        assertEquals(listOf(1, 2), pages)
        assertEquals(2, vm.state.value.entries.size)
        assertEquals(1, vm.firstIndex)
        assertEquals(32, vm.firstOffset)
        vm.handle(SearchEvent.More)
        assertEquals(listOf(1, 2, 3), pages)
        vm.handle(search.copy(order = "pubdate"))
        assertEquals(0, vm.firstIndex)
        assertEquals(0, vm.firstOffset)
        assertEquals(1, vm.state.value.entries.size)
        vm.handle(search.copy(order = "pubdate", revision = 2))
        assertEquals(listOf(1, 2, 3, 1, 1), pages)
    }
}
