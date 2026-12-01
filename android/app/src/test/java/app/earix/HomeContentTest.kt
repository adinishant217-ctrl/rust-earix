package app.earix

import app.earix.ui.EarixDestination
import app.earix.ui.Greetings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The Home copy and the dock are product decisions from the design brief, so a
 * build that silently changes the greetings, their order, or the five
 * destinations must fail here.
 */
class HomeContentTest {
    @Test
    fun `the seven supplied greetings are used verbatim`() {
        assertEquals(
            listOf(
                "Find your next feeling.",
                "The music never ends",
                "Your universe.",
                "Your sound.",
                "Let the sound take over",
                "Stay in rhythm",
                "Keep discovering.",
            ),
            Greetings.all,
        )
    }

    @Test
    fun `greetings rotate through the collection and wrap`() {
        assertEquals(1, Greetings.advance(0))
        assertEquals(6, Greetings.advance(5))
        assertEquals(0, Greetings.advance(6))
        assertEquals("Find your next feeling.", Greetings.at(7))
        assertEquals("Keep discovering.", Greetings.at(-1))
    }

    @Test
    fun `no time based greeting is used`() {
        for (greeting in Greetings.all) {
            val lower = greeting.lowercase()
            assertNotEquals(true, lower.contains("good morning"))
            assertNotEquals(true, lower.contains("good afternoon"))
            assertNotEquals(true, lower.contains("good night"))
        }
    }

    @Test
    fun `the dock has exactly five destinations in the specified order`() {
        assertEquals(5, EarixDestination.dock.size)
        assertEquals(
            listOf("Home", "Library", "Search", "Listen Together", "Settings"),
            EarixDestination.dock.map { it.title },
        )
    }

    @Test
    fun `home is the start destination and notifications are not in the dock`() {
        assertEquals(EarixDestination.HOME, EarixDestination.start)
        assertEquals(EarixDestination.HOME, EarixDestination.dock.first())
        assertEquals(false, EarixDestination.dock.any { it.title.contains("Notification") })
    }
}
