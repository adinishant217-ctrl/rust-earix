package app.earix.ui

/**
 * Home copy and navigation order are plain data on purpose: the greetings and
 * the five dock destinations are product decisions, so they are covered by JVM
 * unit tests instead of being buried in composables.
 */

/** The seven supplied greetings, used verbatim. No time-of-day greetings. */
object Greetings {
    val all: List<String> =
        listOf(
            "Find your next feeling.",
            "The music never ends",
            "Your universe.",
            "Your sound.",
            "Let the sound take over",
            "Stay in rhythm",
            "Keep discovering.",
        )

    /** Index of the greeting that follows [index], wrapping after the seventh. */
    fun advance(index: Int): Int = if (all.isEmpty()) 0 else Math.floorMod(index + 1, all.size)

    /** Greeting at [index], tolerant of wraparound and negative cursors. */
    fun at(index: Int): String = all[Math.floorMod(index, all.size)]
}

/** Every top-level destination. The dock shows exactly these five, in order. */
enum class EarixDestination(val title: String) {
    HOME("Home"),
    LIBRARY("Library"),
    SEARCH("Search"),
    TOGETHER("Listen Together"),
    SETTINGS("Settings"),
    ;

    companion object {
        /** The floating dock, left to right. Home is first and is the start screen. */
        val dock: List<EarixDestination> = listOf(HOME, LIBRARY, SEARCH, TOGETHER, SETTINGS)

        /** The app opens on Home, never on Search. */
        val start: EarixDestination = HOME
    }
}
