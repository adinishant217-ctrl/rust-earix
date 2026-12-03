package app.earix

import app.earix.data.ReleaseInfo
import app.earix.data.ReleaseJson
import app.earix.data.UpdateChecker
import app.earix.data.UpdateResult
import app.earix.data.VersionOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionOrderTest {
    @Test
    fun `a v prefix and a trailing zero do not make a different version`() {
        assertEquals(0, VersionOrder.compare("v1.2.3", "1.2.3"))
        assertEquals(0, VersionOrder.compare("2.0", "2.0.0"))
        assertEquals(0, VersionOrder.compare(" 1.0.0 ", "1.0.0"))
    }

    @Test
    fun `segments compare as numbers`() {
        assertEquals(1, VersionOrder.compare("1.2.4", "1.2.3"))
        assertEquals(-1, VersionOrder.compare("0.9.9", "0.10.0"))
        assertEquals(1, VersionOrder.compare("0.10.0", "0.9.9"))
        assertEquals(1, VersionOrder.compare("2", "1.99.99"))
    }

    @Test
    fun `a prerelease sorts below its release`() {
        assertEquals(-1, VersionOrder.compare("0.1.0-dev", "0.1.0"))
        assertEquals(1, VersionOrder.compare("0.1.0", "0.1.0-dev"))
        assertEquals(1, VersionOrder.compare("0.2.0-dev", "0.1.0"))
    }

    @Test
    fun `unparseable tags degrade instead of inventing an update`() {
        assertEquals(0, VersionOrder.compare("", "0.0.0"))
        assertEquals(0, VersionOrder.compare("nonsense", "0.0.0"))
    }
}

class UpdateResultTest {
    @Test
    fun `a newer tag is available`() {
        val result = UpdateChecker.evaluate("0.1.0-dev", ReleaseInfo("v0.2.0", "https://example.com/r"))
        assertTrue(result is UpdateResult.Available)
        result as UpdateResult.Available
        assertEquals("0.1.0-dev", result.installed)
        assertEquals("v0.2.0", result.latest)
        assertEquals("https://example.com/r", result.url)
    }

    @Test
    fun `the same tag is up to date`() {
        val result = UpdateChecker.evaluate("0.1.0", ReleaseInfo("v0.1.0", "https://example.com/r"))
        assertTrue(result is UpdateResult.UpToDate)
    }

    @Test
    fun `an older published tag is not an update`() {
        val result = UpdateChecker.evaluate("0.3.0", ReleaseInfo("v0.2.9", "https://example.com/r"))
        assertTrue(result is UpdateResult.UpToDate)
    }
}

class ReleaseJsonTest {
    @Test
    fun `fields are read from a release payload`() {
        val json =
            """
            {
              "url": "https://api.github.com/repos/x/y/releases/1",
              "name": "Release \"one\"",
              "tag_name": "v0.2.0",
              "html_url": "https://github.com/x/y/releases/tag/v0.2.0",
              "body": "notes with a colon: and braces { }"
            }
            """.trimIndent()
        assertEquals("v0.2.0", ReleaseJson.stringField(json, "tag_name"))
        assertEquals("https://github.com/x/y/releases/tag/v0.2.0", ReleaseJson.stringField(json, "html_url"))
        assertEquals("Release \"one\"", ReleaseJson.stringField(json, "name"))
        assertNull(ReleaseJson.stringField(json, "missing"))
        assertNull(ReleaseJson.stringField("not json", "tag_name"))
    }

    @Test
    fun `a numeric or null field is not mistaken for a string`() {
        val json = """{"tag_name": null, "draft": false}"""
        assertNull(ReleaseJson.stringField(json, "tag_name"))
        assertNull(ReleaseJson.stringField(json, "draft"))
    }
}
