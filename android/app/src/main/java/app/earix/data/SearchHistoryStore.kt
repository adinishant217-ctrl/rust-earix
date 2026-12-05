package app.earix.data

import app.earix.settings.PreferenceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class SearchHistoryStore(
    private val store: PreferenceStore,
    private val limit: Int = 20,
) {
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    fun entries(): List<String> = decode(store.string(KEY))

    fun add(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        val current = entries()
        if (current.firstOrNull()?.equals(q, ignoreCase = true) == true) return
        val next = (listOf(q) + current.filterNot { it.equals(q, ignoreCase = true) }).take(limit)
        store.putString(KEY, next.joinToString("\n"))
        _revision.update { it + 1 }
    }

    fun clear() {
        store.putString(KEY, "")
        _revision.update { it + 1 }
    }

    private fun decode(raw: String?): List<String> =
        raw?.lineSequence()?.map { it.trim() }?.filter { it.isNotBlank() }?.toList().orEmpty()

    companion object {
        const val PREFS: String = "earix.search_history"
        const val KEY: String = "queries"
    }
}
