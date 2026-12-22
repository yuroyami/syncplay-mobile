package app.theme

import app.theme.SaveableTheme.Companion.toTheme
import app.theme.SaveableTheme.Companion.toThemeOrNull
import com.materialkolor.PaletteStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A saved theme can come from another version of the app, and it must never stop the start (#306). */
class SavedThemeTest {

    @Test
    fun aFieldFromANewerVersionIsIgnored() {
        val saved = SILVER_LAKE.asString().dropLast(1) + ""","sparkles":true}"""
        assertEquals(SILVER_LAKE, saved.toTheme())
    }

    @Test
    fun aStyleFromANewerVersionFallsBackToTheUsualStyle() {
        val saved = """{"name":"Mine","primaryColor":-1,"style":"Holographic"}"""
        assertEquals(SaveableTheme(name = "Mine", primaryColor = -1, style = PaletteStyle.TonalSpot), saved.toTheme())
    }

    @Test
    fun aTextThatIsNoThemeGivesTheDefault() {
        assertEquals(defaultTheme, "garbage".toTheme())
        assertNull("""{"primaryColor":3}""".toThemeOrNull())
    }

    @Test
    fun onlyABuiltInThemeMovesToItsNewName() {
        val mine = SaveableTheme(name = "Trinity", primaryColor = -1)
        assertEquals(TRINITY, mine.migrated(custom = emptyList()))
        assertEquals(mine, mine.migrated(custom = listOf(mine)))
    }
}
