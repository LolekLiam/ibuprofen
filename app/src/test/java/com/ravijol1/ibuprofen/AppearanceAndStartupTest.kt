package com.ravijol1.ibuprofen

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.ravijol1.ibuprofen.ui.theme.AppPalette
import com.ravijol1.ibuprofen.ui.theme.scheme
import org.junit.Assert.*
import org.junit.Test

class AppearanceAndStartupTest {
    @Test fun startupFollowsSessionUnlessExplicitlyRequested() {
        assertEquals(AppTab.Child, launchTab(null, true))
        assertEquals(AppTab.Public, launchTab(null, false))
        assertEquals(AppTab.Child, launchTab(AppTab.Child, false))
        assertEquals(AppTab.Public, launchTab(AppTab.Public, true))
    }

    @Test fun palettePreferencesSurviveAndUnknownNamesFallBack() {
        for (palette in AppPalette.entries) assertEquals(palette, AppPalette.fromName(palette.name))
        assertEquals(AppPalette.Device, AppPalette.fromName(null))
        assertEquals(AppPalette.Device, AppPalette.fromName("missing"))
    }

    @Test fun bothModesHaveReadableTextAndAccents() {
        for (palette in AppPalette.entries) for (dark in listOf(false, true)) {
            val scheme = palette.scheme(dark)
            fun check(foreground: Color, background: Color) {
                val a = foreground.luminance() + 0.05f
                val b = background.luminance() + 0.05f
                assertTrue("$palette dark=$dark $foreground on $background", maxOf(a,b) / minOf(a,b) >= 4.5f)
            }
            check(scheme.onSurface, scheme.surface)
            check(scheme.onSurfaceVariant, scheme.surfaceContainerHigh)
            check(scheme.primary, scheme.surface)
            check(scheme.secondary, scheme.surface)
            check(scheme.tertiary, scheme.surface)
            check(scheme.onPrimary, scheme.primary)
            check(scheme.onPrimaryContainer, scheme.primaryContainer)
            check(scheme.onSecondaryContainer, scheme.secondaryContainer)
        }
    }
}
