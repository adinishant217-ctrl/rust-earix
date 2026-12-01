package app.earix.ui

import android.content.Context

/**
 * Remembers the last greeting shown, so subsequent Home visits continue the
 * rotation instead of restarting it. The cursor survives process death and app
 * restarts; it is device-local state, not account data.
 */
class GreetingStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Returns the next greeting and advances the stored cursor. */
    fun next(): String {
        val stored = prefs.getInt(KEY_INDEX, 0)
        val index = Math.floorMod(stored, Greetings.all.size)
        prefs.edit().putInt(KEY_INDEX, Greetings.advance(index)).apply()
        return Greetings.at(index)
    }

    private companion object {
        const val PREFS = "earix.home"
        const val KEY_INDEX = "greeting_index"
    }
}
