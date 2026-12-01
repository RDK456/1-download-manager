package com.downloadhub.core

import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG contrast for the text colours of every theme in every mode. */
class ThemeContrastTest {
    private fun luminance(color: Long): Double {
        fun channel(shift: Int): Double {
            val v = (color shr shift and 0xFF) / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    private fun ratio(a: Long, b: Long): Double {
        val x = luminance(a)
        val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @Test
    fun textIsReadableInEveryThemeAndMode() {
        val failures = mutableListOf<String>()
        for (palette in ThemePalette.entries) for (mode in ThemeMode.entries) {
            val c = resolveThemeColors(palette, mode)
            fun check(name: String, text: Long, ground: Long, needed: Double) {
                val got = ratio(text, ground)
                if (got < needed) failures += "$palette $mode $name ${"%.2f".format(got)} < $needed"
            }
            for ((where, ground) in listOf("background" to c.background, "surface" to c.surface)) {
                check("onSurface on $where", c.onSurface, ground, 4.5)
                check("muted on $where", c.muted, ground, 4.5)
                check("error on $where", c.error, ground, 4.5)
                // Large text, icons and control outlines need 3 to 1.
                check("faint on $where", c.faint, ground, 3.0)
                check("accent on $where", c.accent, ground, 3.0)
            }
            check("onAccent on accent", c.onAccent, c.accent, 4.5)
            check("onAccentContainer on accentContainer", c.onAccentContainer, c.accentContainer, 4.5)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
