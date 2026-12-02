package bg.sofiatransit.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Favourite stop groups, ordered by the time they were added. */
class Favorites(context: Context) {
    private val prefs = context.getSharedPreferences("favorites", Context.MODE_PRIVATE)
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<String>> = _items

    private fun load(): List<String> =
        prefs.getString("stops", "")!!.split('\n').filter { it.isNotBlank() }

    fun isFavorite(key: String) = key in _items.value

    fun toggle(key: String) {
        val cur = _items.value
        val next = if (key in cur) cur - key else cur + key
        prefs.edit().putString("stops", next.joinToString("\n")).apply()
        _items.value = next
    }
}
