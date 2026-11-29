package com.mobius.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test untuk v8.8 Models (Settings → "Models" + fallback chain).
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.ai.ModelProvidersTest"`
 * (pakai Gradle 8.9 cache, JANGAN ./gradlew — lihat AGENTS.md).
 *
 * Yang diuji di sini: logika pemilihan rantai fallback yang murni (pure
 * Kotlin, tanpa Android, tanpa DataStore, tanpa HTTP) + codec JSON daftar
 * provider + seed migrasi key OpenRouter lama. [AIRouter.generate] sendiri
 * TIDAK diuji di sini — ia butuh PermissionManager (Android Context) dan
 * CloudAI/OnDeviceAI sungguhan, jadi butuh Robolectric / perangkat (pola
 * yang sama seperti GoalCheckerTest: logika gate diuji, loop-nya dibuktikan
 * dengan membaca diff AIRouter.kt).
 *
 * Batasan:
 * - Test ini membuktikan rantai yang dipilih benar, BUKAN bahwa AIRouter
 *   benar-benar memanggil provider itu di titik yang tepat — itu hanya bisa
 *   dibuktikan dengan membaca diff AIRouter.kt (loop fallbackChain) atau
 *   dengan test perangkat.
 * - Tidak ada test HTTP di sini: OpenAiCompatibleAI memanggil endpoint
 *   sungguhan, jadi hanya bisa dibuktikan di perangkat / emulator.
 */
class ModelProvidersTest {

    private fun seeded(): List<ModelProvider> =
        ModelProvider.seedDefaults("sk-or-legacy-key", "nvidia/nemotron-3.5-lightning:free")

    private fun custom(
        id: String = "custom-1",
        enabled: Boolean = true,
        apiKey: String = "sk-custom",
        endpoint: String = "https://example.com/v1/chat/completions",
        model: String = "custom-model",
    ) = ModelProvider(
        id = id,
        displayName = "Custom",
        endpoint = endpoint,
        apiKey = apiKey,
        model = model,
        enabled = enabled,
        builtin = false,
    )

    // --- fallbackChain: urutan + skip ---------------------------------------

    @Test
    fun `semua toggle ON dan key ada - urutan OpenRouter Lebrel custom`() {
        val providers = seeded().map {
            if (it.id == ModelProvider.ID_LEBREL) it.copy(apiKey = "leb_live_test") else it
        } + custom()
        val chain = ModelProvider.fallbackChain(providers)
        assertEquals(
            listOf("openrouter", "lebrel", "custom-1"),
            chain.map { it.id },
        )
    }

    @Test
    fun `Gemini tidak pernah masuk rantai fallback`() {
        val chain = ModelProvider.fallbackChain(seeded())
        assertTrue(chain.none { it.id == ModelProvider.ID_GEMINI })
    }

    @Test
    fun `provider OFF dilewati`() {
        val providers = seeded() + custom(id = "custom-off", enabled = false)
        val chain = ModelProvider.fallbackChain(providers)
        // Lebrel di seeded() belum ada key, jadi rantai hanya OpenRouter.
        assertEquals(listOf("openrouter"), chain.map { it.id })
    }

    @Test
    fun `Lebrel OFF - OpenRouter tetap pertama`() {
        val providers = seeded().map {
            if (it.id == ModelProvider.ID_LEBREL) it.copy(enabled = false) else it
        } + custom()
        val chain = ModelProvider.fallbackChain(providers)
        assertEquals(listOf("openrouter", "custom-1"), chain.map { it.id })
    }

    @Test
    fun `key kosong dilewati - Lebrel tanpa key tidak masuk rantai`() {
        // Seed default: Lebrel belum ada key -> hanya OpenRouter yang lolos.
        val chain = ModelProvider.fallbackChain(seeded())
        assertEquals(listOf("openrouter"), chain.map { it.id })
    }

    @Test
    fun `Lebrel dengan key masuk rantai setelah OpenRouter`() {
        val providers = seeded().map {
            if (it.id == ModelProvider.ID_LEBREL) it.copy(apiKey = "leb_live_test") else it
        }
        val chain = ModelProvider.fallbackChain(providers)
        assertEquals(listOf("openrouter", "lebrel"), chain.map { it.id })
    }

    @Test
    fun `endpoint kosong dilewati meski key ada`() {
        val providers = seeded() + custom(endpoint = "")
        val chain = ModelProvider.fallbackChain(providers)
        assertEquals(listOf("openrouter"), chain.map { it.id })
    }

    @Test
    fun `semua OFF atau tanpa key - rantai kosong`() {
        val providers = seeded().map { it.copy(enabled = false) }
        assertTrue(ModelProvider.fallbackChain(providers).isEmpty())
        assertTrue(ModelProvider.fallbackChain(seeded().map { it.copy(apiKey = "") }).isEmpty())
    }

    // --- seedDefaults: migrasi key lama -------------------------------------

    @Test
    fun `seed memigrasi key dan model OpenRouter lama`() {
        val providers = seeded()
        val openRouter = providers.first { it.id == ModelProvider.ID_OPENROUTER }
        assertEquals("sk-or-legacy-key", openRouter.apiKey)
        assertEquals("nvidia/nemotron-3.5-lightning:free", openRouter.model)
        assertEquals(ModelProvider.OPENROUTER_ENDPOINT, openRouter.endpoint)
        assertTrue(openRouter.enabled)
        assertTrue(openRouter.builtin)
    }

    @Test
    fun `seed tanpa legacy - OpenRouter pakai model default, Lebrel terisi`() {
        val providers = ModelProvider.seedDefaults("", "")
        val openRouter = providers.first { it.id == ModelProvider.ID_OPENROUTER }
        assertEquals("", openRouter.apiKey)
        assertEquals(com.mobius.core.AppConfig.DEFAULT_OPENROUTER_MODEL, openRouter.model)
        val lebrel = providers.first { it.id == ModelProvider.ID_LEBREL }
        assertEquals(ModelProvider.LEBREL_ENDPOINT, lebrel.endpoint)
        assertEquals(ModelProvider.DEFAULT_LEBREL_MODEL, lebrel.model)
        assertEquals("", lebrel.apiKey)
        assertTrue(lebrel.enabled)
        val gemini = providers.first { it.id == ModelProvider.ID_GEMINI }
        assertEquals("", gemini.endpoint)
        assertTrue(gemini.builtin)
    }

    // --- codec JSON: round-trip ---------------------------------------------

    @Test
    fun `encode lalu decode menghasilkan daftar yang sama`() {
        val original = seeded().map {
            if (it.id == ModelProvider.ID_LEBREL) it.copy(apiKey = "leb_live_x") else it
        } + custom()
        val decoded = ModelProvider.decodeList(ModelProvider.encodeList(original))
        assertEquals(original, decoded)
    }

    @Test
    fun `decode JSON rusak menghasilkan null`() {
        assertEquals(null, ModelProvider.decodeList("bukan json"))
        assertEquals(null, ModelProvider.decodeList(""))
        assertEquals(null, ModelProvider.decodeList("[]"))
    }

    // --- providerLabel -------------------------------------------------------

    @Test
    fun `label builtin pakai id, custom pakai nama tampilan`() {
        val providers = seeded() + custom()
        assertEquals("openrouter", AIRouter.providerLabel(providers[1]))
        assertEquals("lebrel", AIRouter.providerLabel(providers[2]))
        assertEquals("Custom", AIRouter.providerLabel(providers[3]))
    }
}
