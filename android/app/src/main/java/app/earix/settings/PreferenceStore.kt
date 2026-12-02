package app.earix.settings

import android.content.Context

/**
 * The narrow persistence surface the settings and history stores need.
 *
 * Android's `SharedPreferences` is only one implementation; unit tests use an
 * in-memory one. Keeping the interface this small is what makes the stores
 * testable on the JVM without an emulator.
 */
interface PreferenceStore {
    fun string(key: String): String?

    fun boolean(key: String, default: Boolean): Boolean

    fun int(key: String, default: Int): Int

    fun putString(key: String, value: String)

    fun putBoolean(key: String, value: Boolean)

    fun putInt(key: String, value: Int)
}

/** Single `SharedPreferences` file behind [PreferenceStore]. Writes are applied async. */
class SharedPreferenceStore(
    context: Context,
    name: String = SettingsKeys.PREFS,
) : PreferenceStore {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)

    override fun string(key: String): String? = prefs.getString(key, null)

    override fun boolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    override fun int(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }
}
