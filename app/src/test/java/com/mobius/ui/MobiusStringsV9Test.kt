package com.mobius.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v9.0 — new string groups + English default.
 *
 * Pure JVM: [stringsFor] is a plain function over the two tables.
 * - Every v9.0 group exists in BOTH tables with non-blank values
 *   (the compiler enforces presence; this enforces content).
 * - The English table really reads English for the new screens.
 * - The default table (what the app shows with no stored preference)
 *   is English: [LocalStrings]'s default + [currentStrings] both point
 *   at [StringsEn]. (LanguageManager's DataStore default — unknown /
 *   absent value reads EN — is the same rule in code; it needs a
 *   Context, so it is verified by reading, not by this test.)
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ui.MobiusStringsV9Test"`
 * (Gradle 8.9 cache binary, never ./gradlew — see AGENTS.md.)
 */
class MobiusStringsV9Test {

    @Test
    fun `english table has the v9_0 groups in English`() {
        val s = StringsEn
        assertEquals("Skills", s.drawer.drawerSkills)
        assertEquals("Skills", s.v9.skills.skillsTitle)
        assertTrue(s.v9.skills.skillsAddButton.contains("Add Skill"))
        assertTrue(s.v9.skills.skillsSubtitle.contains("without an app update"))
        assertEquals("Export", s.v9.export.exportTitle)
        assertEquals("Copy all", s.v9.chatMenu.chatMenuCopyAll)
        assertEquals("Select all", s.v9.chatMenu.chatMenuSelectAll)
        assertEquals("Delete conversation", s.v9.chatMenu.chatMenuDelete)
        assertEquals("Theme", s.v9.theme.themeLabel)
        assertEquals("Dark", s.v9.theme.themeDark)
        assertEquals("Light", s.v9.theme.themeLight)
        assertEquals("Cancelled", s.v9.bubbleStop.bubbleCancelled)
    }

    @Test
    fun `indonesian table keeps the v9_0 groups in Indonesian`() {
        val s = StringsId
        assertEquals("Skills", s.drawer.drawerSkills)
        assertTrue(s.v9.skills.skillsAddButton.contains("Tambah Skill"))
        assertEquals("Ekspor", s.v9.export.exportTitle)
        assertEquals("Salin semua", s.v9.chatMenu.chatMenuCopyAll)
        assertEquals("Pilih semua", s.v9.chatMenu.chatMenuSelectAll)
        assertEquals("Hapus percakapan", s.v9.chatMenu.chatMenuDelete)
        assertEquals("Tema", s.v9.theme.themeLabel)
        assertEquals("Gelap", s.v9.theme.themeDark)
        assertEquals("Terang", s.v9.theme.themeLight)
        assertEquals("Dibatalkan", s.v9.bubbleStop.bubbleCancelled)
    }

    @Test
    fun `stringsFor EN and ID differ on the new groups`() {
        val en = stringsFor(AppLanguage.EN)
        val id = stringsFor(AppLanguage.ID)
        // Note: skillsTitle is "Skills" in both languages (proper noun),
        // so it is deliberately NOT asserted different here.
        assertNotEquals(en.v9.export.exportTitle, id.v9.export.exportTitle)
        assertNotEquals(en.v9.chatMenu.chatMenuCopyAll, id.v9.chatMenu.chatMenuCopyAll)
        assertNotEquals(en.v9.theme.themeDark, id.v9.theme.themeDark)
        assertNotEquals(en.v9.bubbleStop.bubbleCancelled, id.v9.bubbleStop.bubbleCancelled)
    }

    @Test
    fun `default strings are English`() {
        // The core's currentStrings starts at StringsEn (v9.0: English
        // default). LocalStrings' own default is the same table — it is
        // set in the staticCompositionLocalOf initializer in MobiusStrings.
        assertEquals(StringsEn, currentStrings)
    }

    @Test
    fun `every v9_0 string is non-blank in both languages`() {
        for (s in listOf(StringsEn, StringsId)) {
            val values = listOf(
                s.drawer.drawerSkills,
                s.v9.skills.skillsTitle, s.v9.skills.skillsSubtitle, s.v9.skills.skillsAddButton,
                s.v9.skills.skillsAddHint, s.v9.skills.skillsDescPlaceholder,
                s.v9.skills.skillsTriggersPlaceholder, s.v9.skills.skillsDrafting,
                s.v9.skills.skillsDraftReady, s.v9.skills.skillsInvalid, s.v9.skills.skillsSaved,
                s.v9.skills.skillsSaveFailed, s.v9.skills.skillsApproveTitle,
                s.v9.skills.skillsDeleteTitle, s.v9.skills.skillsDeleteConfirm,
                s.v9.skills.skillsTriggersLabel, s.v9.skills.skillsCustomBadge,
                s.v9.skills.skillsBuiltinBadge, s.v9.skills.skillsEmpty, s.v9.skills.skillsRunLogged,
                s.v9.export.exportTitle, s.v9.export.exportChooseFormat, s.v9.export.exportCsv,
                s.v9.export.exportMarkdown, s.v9.export.exportTxt, s.v9.export.exportPdf,
                s.v9.export.exportSaved, s.v9.export.exportFailed, s.v9.export.exportEmpty,
                s.v9.export.exportShare, s.v9.export.exportDocxUnavailable,
                s.v9.chatMenu.chatMenuCopyAll, s.v9.chatMenu.chatMenuSelectAll,
                s.v9.chatMenu.chatMenuDelete, s.v9.chatMenu.chatMenuExport,
                s.v9.chatMenu.chatMenuTitle, s.v9.chatMenu.chatCopiedAll,
                s.v9.theme.themeLabel, s.v9.theme.themeDark, s.v9.theme.themeLight,
                s.v9.bubbleStop.bubbleCancelled, s.v9.bubbleStop.bubbleTapToStop,
            )
            for (v in values) assertTrue("blank string in v9.0 group", v.isNotBlank())
        }
    }
}
