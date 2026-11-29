package com.mobius.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v9.0 — light theme (F).
 *
 * Pure JVM (Color/luminance are plain Kotlin, no device needed):
 * - the light scheme really is light (bright background, dark text) and
 *   the dark scheme really is dark;
 * - text on background meets WCAG AA for normal text (contrast >= 4.5)
 *   in BOTH schemes — i.e. no screen's text can "disappear" in the
 *   light theme because of the scheme itself;
 * - the logo accent (primary/secondary) is IDENTICAL in both schemes
 *   (the logo does not change with the theme).
 *
 * What this does NOT prove (needs the phone): that every individual
 * screen renders correctly in the light theme. The code sweep for that
 * is documented in the v9.0 BUILD-LOG entry: no hardcoded text/background
 * colors remain outside the two schemes (grep Color(0xFF) in ui/ +
 * bubble/ returns only the schemes, the logo gradient, and white text
 * on gradient surfaces), and LocalContentColor provides onSurface in
 * both composition roots.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ui.ThemeTest"`
 * (Gradle 8.9 cache binary, never ./gradlew — see AGENTS.md.)
 */
class ThemeTest {

    /** WCAG contrast ratio between two colors (1.0 = identical, 21.0 = max). */
    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble() + 0.05
        val lb = b.luminance().toDouble() + 0.05
        return maxOf(la, lb) / minOf(la, lb)
    }

    @Test
    fun `dark scheme is dark and light scheme is light`() {
        val dark = themeScheme(dark = true)
        val light = themeScheme(dark = false)
        assertTrue(dark.background.luminance() < 0.1f)
        assertTrue(dark.onBackground.luminance() > 0.8f)
        assertTrue(light.background.luminance() > 0.9f)
        assertTrue(light.onBackground.luminance() < 0.1f)
        assertNotEquals(dark.background, light.background)
    }

    @Test
    fun `text on background meets WCAG AA in both schemes`() {
        for (dark in listOf(true, false)) {
            val s = themeScheme(dark)
            assertTrue("background/onBackground dark=$dark", contrast(s.background, s.onBackground) >= 4.5)
            assertTrue("surface/onSurface dark=$dark", contrast(s.surface, s.onSurface) >= 4.5)
            assertTrue("surfaceVariant/onSurfaceVariant dark=$dark", contrast(s.surfaceVariant, s.onSurfaceVariant) >= 4.5)
            assertTrue("surfaceContainer/onSurface dark=$dark", contrast(s.surfaceContainer, s.onSurface) >= 4.5)
        }
    }

    @Test
    fun `logo accent is identical in both schemes`() {
        val dark = themeScheme(dark = true)
        val light = themeScheme(dark = false)
        // The logo gradient (primary/secondary) is identical — the logo
        // does not change with the theme.
        assertEquals(dark.primary, light.primary)
        assertEquals(dark.secondary, light.secondary)
        assertEquals(dark.onPrimary, light.onPrimary)
        // Tertiary INTENTIONALLY differs: the dark scheme's lavender
        // (#B388FF) is unreadable as text on a paper-white background,
        // so the light scheme uses the darker logo purple (#7C4DFF)
        // instead. Same family, darker value for legibility.
        assertEquals(Color(0xFFB388FF), dark.tertiary)
        assertEquals(Color(0xFF7C4DFF), light.tertiary)
    }

    @Test
    fun `error text is readable on its container in both schemes`() {
        for (dark in listOf(true, false)) {
            val s = themeScheme(dark)
            assertTrue("errorContainer/onErrorContainer dark=$dark", contrast(s.errorContainer, s.onErrorContainer) >= 4.5)
        }
    }
}
