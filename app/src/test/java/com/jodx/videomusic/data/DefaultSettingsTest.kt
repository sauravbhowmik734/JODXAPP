package com.jodx.videomusic.data

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultSettingsTest {
    @Test
    fun everySwitchIsListed() {
        val source = File("src/main/java/com/jodx/videomusic/data/ThemePreferences.kt").readText()
        val listed = File("../default-settings/DEFAULT_SETTINGS.md").readLines()
            .map { it.substringBefore(':') }.toSet()
        val state = Regex("^last_|_migrated|migration|_seen|_completed|_shown|_dismissed|_at$|_version|^library_tab$|_sort")
        val missing = Regex("""getBoolean\(\s*(KEY_\w+)""").findAll(source)
            .mapNotNull { match ->
                Regex("""const val ${match.groupValues[1]}\s*=\s*"([^"]+)\"""").find(source)?.groupValues?.get(1)
            }
            .filter { !state.containsMatchIn(it) && it !in listed }
            .toSet()
        assertTrue("Add to DEFAULT_SETTINGS.md: $missing", missing.isEmpty())
    }
}
