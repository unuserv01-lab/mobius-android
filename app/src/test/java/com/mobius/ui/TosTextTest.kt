package com.mobius.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v8.7 TOS halaman depan ([TosText]).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ui.TosTextTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji: ISI teks TOS-nya — klausa tanggung jawab penuh pengguna harus
 * selalu ada di versi singkat DAN versi lengkap, dan versi lengkap harus
 * selalu memuat ketujuh bagian. Kalau seseorang mengedit TosText dan
 * menghilangkan klausa itu, tes ini yang menangkapnya. Tampilan layarnya
 * (TosScreen) tidak diuji di sini — butuh perangkat / Robolectric.
 */
class TosTextTest {

    @Test
    fun `short version carries the full-responsibility clause`() {
        assertTrue(
            "TOS singkat harus memuat klausa tanggung jawab penuh pengguna",
            "YOUR FULL RESPONSIBILITY" in TosText.SHORT,
        )
        assertTrue(
            "TOS singkat harus menyebut aplikasi ini sensitif",
            "sensitive app" in TosText.SHORT,
        )
        assertTrue(
            "TOS singkat harus menyebut persetujuan untuk tindakan berisiko",
            "ask for your approval" in TosText.SHORT,
        )
    }

    @Test
    fun `full version carries all seven sections`() {
        for (section in listOf(
            "1. WHAT IS MOBIUS",
            "2. THIS APP IS SENSITIVE",
            "3. FULL RESPONSIBILITY LIES WITH THE USER",
            "4. CONSENT AND PERMISSIONS",
            "5. DATA AND PRIVACY",
            "6. LIMITATIONS",
            "7. AGREEMENT",
        )) {
            assertTrue("TOS lengkap harus memuat bagian \"$section\"", section in TosText.FULL)
        }
    }

    @Test
    fun `full version states user responsibility without exception`() {
        assertTrue(
            "TOS lengkap harus menyatakan tanggung jawab penuh pengguna",
            "YOUR FULL RESPONSIBILITY" in TosText.FULL,
        )
        assertTrue(
            "TOS lengkap harus menyatakan pengembang tidak bertanggung jawab",
            "The developer and the app are not responsible" in TosText.FULL,
        )
    }
}
