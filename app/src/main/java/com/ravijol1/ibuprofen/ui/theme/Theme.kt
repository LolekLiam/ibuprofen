package com.ravijol1.ibuprofen.ui.theme

import androidx.compose.material3.Shapes
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.lerp
import androidx.compose.runtime.remember
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private fun opaque(rgb: Int) = Color(rgb or 0xFF000000.toInt())

// Each set specifies the canvas and three accents. Containers inherit the same undertone.
internal data class Tones(val base: Color, val primary: Color, val secondary: Color, val tertiary: Color) {
    constructor(base: Int, primary: Int, secondary: Int, tertiary: Int) :
        this(opaque(base), opaque(primary), opaque(secondary), opaque(tertiary))
}

enum class AppPalette(val label: String, internal val light: Tones, internal val dark: Tones) {
    Device("Device colors", Tones(0xFAF8FF, 0x365E9D, 0x565F73, 0x3B6659), Tones(0x121318, 0xAAC7FF, 0xBFC6DC, 0xA8D1C4)),
    Catppuccin("Catppuccin", Tones(0xEFF1F5, 0x7939CE, 0x1957C2, 0xAC2452), Tones(0x1E1E2E, 0xCBA6F7, 0x89B4FA, 0xF5C2E7)),
    GitHub("GitHub", Tones(0xFFFFFF, 0x0969DA, 0x1A7F37, 0x8250DF), Tones(0x0D1117, 0x58A6FF, 0x56D364, 0xBC8CFF)),
    Nord("Nord", Tones(0xECEFF4, 0x375C79, 0x326468, 0x754F70), Tones(0x2E3440, 0x88C0D0, 0xA3BE8C, 0xC19CBA)),
    Dracula("Dracula", Tones(0xFAF8FF, 0x7040AD, 0xA42763, 0x136957), Tones(0x282A36, 0xBD93F9, 0xFF79C6, 0x50FA7B)),
    Gruvbox("Gruvbox", Tones(0xFBF1C7, 0x934115, 0x5C621A, 0x80516B), Tones(0x282828, 0xFABD2F, 0xB8BB26, 0xFE8019)),
    Solarized("Solarized", Tones(0xFDF6E3, 0x106499, 0x116A64, 0x895900), Tones(0x002B36, 0x72BBEF, 0x57CBC3, 0xE2B34A)),
    TokyoNight("Tokyo Night", Tones(0xF1F2FA, 0x304DA3, 0x7842A2, 0x0C686A), Tones(0x1A1B26, 0x7AA2F7, 0xBB9AF7, 0x7DCFFF)),
    RosePine("Rosé Pine", Tones(0xFAF4ED, 0x874264, 0x286983, 0x73548E), Tones(0x191724, 0xEBBCBA, 0x9CCFD8, 0xC4A7E7)),
    One("One", Tones(0xFAFAFA, 0x155EAC, 0x813FA9, 0x27733A), Tones(0x282C34, 0x61AFEF, 0xC678DD, 0x98C379)),
    Everforest("Everforest", Tones(0xFDF6E3, 0x46602B, 0x246762, 0x94503A), Tones(0x2D353B, 0xA7C080, 0x83C092, 0xE69875)),
    Monokai("Monokai", Tones(0xFCFAF3, 0xAC2159, 0x496715, 0x7450AC), Tones(0x272822, 0xFF689E, 0xA6E22E, 0xAE81FF)),
    Ocean("Ocean", Tones(0xF0FAFF, 0x005D8A, 0x006969, 0x4156AB), Tones(0x051A2A, 0x62CDFF, 0x54E2CB, 0xB4BEFF)),
    Sakura("Sakura", Tones(0xFFF6F9, 0xA32857, 0x7F456C, 0x725298), Tones(0x261720, 0xFFABC7, 0xEEAFDD, 0xD5B7FF)),
    Sunset("Sunset", Tones(0xFFF7F2, 0xA53C17, 0x9C365B, 0x785519), Tones(0x231718, 0xFF9B71, 0xFF9ABF, 0xFFD389)),
    Mint("Mint", Tones(0xF1FCF6, 0x00664D, 0x246456, 0x215F87), Tones(0x0B201B, 0x62DFB3, 0x9AD3C0, 0x82C9FF)),
    Mono("Monochrome", Tones(0xFFFFFF, 0x202020, 0x494949, 0x595959), Tones(0x171717, 0xF4F4F4, 0xCCCCCC, 0xBBBBBB)),
    Black("AMOLED", Tones(0xFFFFFF, 0x274696, 0x3B4D71, 0x5D437F), Tones(0x000000, 0xA9C6FF, 0xBBCBE6, 0xD8BDFF));

    companion object {
        fun fromName(name: String?) = entries.firstOrNull { it.name == name } ?: Device
    }
}

internal fun AppPalette.scheme(darkTheme: Boolean): ColorScheme {
    val (base, primary, secondary, tertiary) = if (darkTheme) dark else light
    val defaults = if (darkTheme) darkColorScheme() else lightColorScheme()
    val ink = lerp(base, if (darkTheme) Color.White else Color.Black, 0.91f)
    val contrast = if (darkTheme) Color.Black else Color.White
    fun surface(amount: Float) = lerp(base, ink, amount)
    fun container(accent: Color) = lerp(base, accent, if (darkTheme) 0.24f else 0.17f)
    return defaults.copy(
        primary = primary, onPrimary = contrast, primaryContainer = container(primary), onPrimaryContainer = ink,
        secondary = secondary, onSecondary = contrast, secondaryContainer = container(secondary), onSecondaryContainer = ink,
        tertiary = tertiary, onTertiary = contrast, tertiaryContainer = container(tertiary), onTertiaryContainer = ink,
        background = base, onBackground = ink, surface = base, onSurface = ink, surfaceTint = primary,
        surfaceVariant = surface(0.10f), onSurfaceVariant = surface(0.78f),
        surfaceContainerLowest = if (darkTheme) lerp(base, Color.Black, 0.2f) else Color.White,
        surfaceContainerLow = surface(0.035f), surfaceContainer = surface(0.06f),
        surfaceContainerHigh = surface(0.09f), surfaceContainerHighest = surface(0.13f),
        surfaceBright = if (darkTheme) surface(0.17f) else base,
        surfaceDim = if (darkTheme) base else surface(0.15f),
        outline = surface(0.56f), outlineVariant = surface(0.23f),
        inverseSurface = ink, inverseOnSurface = base, inversePrimary = if (darkTheme) light.primary else dark.primary
    )
}

@Composable
internal fun AppPalette.currentScheme(darkTheme: Boolean): ColorScheme {
    val context = LocalContext.current
    if (this == AppPalette.Device && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    return remember(this, darkTheme) { scheme(darkTheme) }
}

@Composable
fun IbuprofenTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    palette: AppPalette = AppPalette.Device,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = palette.currentScheme(darkTheme),
        typography = Typography,
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(20.dp), large = RoundedCornerShape(28.dp)),
        content = content
    )
}
