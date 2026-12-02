package app.earix

import app.earix.settings.PreferenceStore

/** Test implementation of [PreferenceStore]; also exposes the raw map for assertions. */
class InMemoryPreferenceStore : PreferenceStore {
    private val values = mutableMapOf<String, Any>()

    val raw: Map<String, Any>
        get() = values.toMap()

    override fun string(key: String): String? = values[key] as? String

    override fun boolean(
        key: String,
        default: Boolean,
    ): Boolean = values[key] as? Boolean ?: default

    override fun int(
        key: String,
        default: Int,
    ): Int = values[key] as? Int ?: default

    override fun putString(
        key: String,
        value: String,
    ) {
        values[key] = value
    }

    override fun putBoolean(
        key: String,
        value: Boolean,
    ) {
        values[key] = value
    }

    override fun putInt(
        key: String,
        value: Int,
    ) {
        values[key] = value
    }
}
