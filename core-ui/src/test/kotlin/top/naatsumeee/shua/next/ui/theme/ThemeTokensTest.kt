package top.naatsumeee.shua.next.ui.theme

import top.naatsumeee.shua.next.contract.theme.UiStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThemeTokensTest {
    @Test
    fun exportsThemeTokensForAllSixStyles() {
        UiStyle.entries.forEach { style ->
            val light = exportThemeTokens(style, dark = false)
            val dark = exportThemeTokens(style, dark = true)
            assertEquals(style.id, light.styleId)
            assertEquals(false, light.dark)
            assertEquals(true, dark.dark)
            assertTrue(light.background.startsWith("#"))
            assertTrue(dark.primary.startsWith("#"))
        }
    }
}
