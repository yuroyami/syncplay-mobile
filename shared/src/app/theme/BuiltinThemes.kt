package app.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.PaletteStyle


val defaultTheme: SaveableTheme
    get() = TRINITY

/** The default theme: the Trinity brand colors (ultraviolet, orchid, coral) seed a dark scheme. */
val TRINITY = SaveableTheme(
    name = "Violet",
    primaryColor = Theming.NeoSP1.toArgb(),
    secondaryColor = Theming.NeoSP2.toArgb(),
    tertiaryColor = Theming.NeoSP3.toArgb(),
    contrast = 0.0,
    isDark = true,
    isAMOLED = false,
    style = PaletteStyle.TonalSpot,
    syncplayGradients = true
)

/** The light version of [TRINITY]: the same brand seeds on a light scheme. */
val DAYLIGHT = SaveableTheme(
    name = "Daylight",
    primaryColor = Theming.NeoSP1.toArgb(),
    secondaryColor = Theming.NeoSP2.toArgb(),
    tertiaryColor = Theming.NeoSP3.toArgb(),
    contrast = 0.0,
    isDark = false,
    isAMOLED = false,
    style = PaletteStyle.TonalSpot,
    syncplayGradients = true
)

/** An AMOLED theme: an orange-red primary, pink neutral tones and the Rainbow palette style. */
val PYNCSLAY = SaveableTheme(
    name = "Neon",
    primaryColor = -44800,
    secondaryColor = -13794424,
    tertiaryColor = -2654317,
    neutralColor = -29276,
    neutralVariantColor = -16777216,
    contrast = 0.0,
    isAMOLED = true,
    style = PaletteStyle.Rainbow,
    syncplayGradients = false
)

/** An AMOLED theme: pure black backgrounds with a silver accent, so controls stay visible. */
val GrayOLED = SaveableTheme(
    name = "GrayOLED",
    primaryColor = Color(0xFFCFCFCF).toArgb(),
    secondaryColor = Color(0xFF9E9E9E).toArgb(),
    tertiaryColor = Color(0xFF8A8A8A).toArgb(),
    neutralColor = Color.Black.toArgb(),
    neutralVariantColor = Color.Black.toArgb(),
    contrast = 0.0,
    isDark = true,
    isAMOLED = true,
    style = PaletteStyle.Neutral,
    syncplayGradients = false
)

/** A dark theme: a warm amber primary over dark gray backgrounds, in the Neutral palette style. */
val ALLEY_LAMP = SaveableTheme(
    name = "Alley Lamp",
    primaryColor = Color(255, 214, 111).toArgb(),
    secondaryColor = Color(35, 35, 35).toArgb(),
    tertiaryColor = Color(35, 35, 35).toArgb(),
    neutralColor = Color(35, 35, 35).toArgb(),
    neutralVariantColor = Color.Gray.toArgb(),
    isDark = true,
    style = PaletteStyle.Neutral,
    syncplayGradients = false
)

val SILVER_LAKE = SaveableTheme(
    name = "Silver Lake",
    primaryColor = Color(179, 179, 179, 255).toArgb(),
    secondaryColor = Color(104, 136, 190).toArgb(),
    tertiaryColor = Color(61, 80, 113, 255).toArgb(),
    neutralColor = Color(204, 219, 238).toArgb(),
    isDark = true,
    style = PaletteStyle.Neutral,
    syncplayGradients = true
)

/**
 * Maps a built-in theme that was saved under its old name to the current theme object. A theme in
 * [custom], the user's own themes, stays as it is, even under such a name (#307).
 */
fun SaveableTheme.migrated(custom: Collection<SaveableTheme>): SaveableTheme = when {
    this in custom -> this
    name == "Trinity" -> TRINITY
    name == "PyncSlay" -> PYNCSLAY
    else -> this
}
