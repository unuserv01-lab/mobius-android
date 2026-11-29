package com.mobius.core

import kotlinx.coroutines.CoroutineExceptionHandler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Regression test untuk v8.3 ITEM 4 (PENANGKAP CRASH).
 *
 * Konteks (26 Nov 2026): aplikasi mati total setelah satu perintah
 * aksesibilitas tanpa jejak apa pun — tidak ada UncaughtExceptionHandler
 * dan tidak ada CoroutineExceptionHandler di aplikasi. Test ini membuktikan
 * penangkapnya terpasang dan jalur tulis-file-nya benar-benar menulis.
 *
 * Run: `./gradlew testDebugUnitTest --tests "com.mobius.core.CrashReporterTest"`
 *
 * Pola sama seperti MobiusStringsParamCountTest: JUnit biasa, tanpa
 * Robolectric, tanpa Application sungguhan, tanpa crash sungguhan.
 * Yang diuji adalah fungsi inti [CrashReporter] yang menerima [File] /
 * lambda `report` — overload yang menerima Context hanya thin wrapper
 * di atas fungsi-fungsi ini dan TIDAK diuji di sini (lihat Batasan).
 *
 * CATATAN: dua test di bawah memasang handler global JVM
 * (Thread.setDefaultUncaughtExceptionHandler) — handler lama selalu
 * dipulihkan di `finally`, dan handler yang dipasang TIDAK PERNAH
 * dipanggil oleh JVM selama test (hanya dipanggil manual), jadi tidak ada
 * proses test yang dimatikan.
 */
class CrashReporterTest {

    private val tempDir: File = Files.createTempDirectory("crash-reporter-test").toFile()

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

    private fun crashFile() = File(tempDir, CrashReporter.CRASH_FILE_NAME)

    @Test
    fun `writeCrashReport writes timestamp source exception and stacktrace`() {
        val file = crashFile()
        val boom = RuntimeException("simulasi crash aksesibilitas")

        val ok = CrashReporter.writeCrashReport(file, boom, source = "uncaught")

        assertTrue("writeCrashReport harus berhasil", ok)
        assertTrue("file crash harus ada", file.exists())
        val text = file.readText()
        assertTrue("harus ada header", text.contains("=== MOBIUS CRASH ==="))
        assertTrue("harus ada timestamp", text.contains("timestamp: "))
        assertTrue("harus ada source", text.contains("source: uncaught"))
        assertTrue("harus ada nama exception", text.contains("java.lang.RuntimeException"))
        assertTrue("harus ada pesan", text.contains("simulasi crash aksesibilitas"))
        assertTrue("harus ada stacktrace", text.contains("CrashReporterTest"))
    }

    @Test
    fun `writeCrashReport overwrites previous crash with the latest one`() {
        val file = crashFile()
        CrashReporter.writeCrashReport(file, IllegalStateException("crash pertama"))
        CrashReporter.writeCrashReport(file, IllegalArgumentException("crash kedua"))

        val text = file.readText()
        assertTrue("file harus berisi crash terbaru", text.contains("crash kedua"))
        assertFalse(
            "file TIDAK boleh berisi crash lama (timpa, bukan append)",
            text.contains("crash pertama"),
        )
    }

    @Test
    fun `writeCrashReport never throws and returns false on unwritable path`() {
        // Parent adalah file biasa, bukan direktori -> mkdirs/writeText gagal.
        val blocker = File(tempDir, "blocker").apply { writeText("x") }
        val impossible = File(blocker, CrashReporter.CRASH_FILE_NAME)

        val ok = CrashReporter.writeCrashReport(impossible, RuntimeException("boom"))

        assertFalse("tulis gagal harus return false, bukan melempar", ok)
    }

    @Test
    fun `installUncaughtHandler installs handler and writes file when invoked`() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val file = crashFile()
            val installed = CrashReporter.installUncaughtHandler { throwable ->
                CrashReporter.writeCrashReport(file, throwable, source = "uncaught")
            }

            assertNotNull("handler harus terpasang", installed)
            assertSame(
                "handler yang dipasang harus jadi default handler JVM",
                installed,
                Thread.getDefaultUncaughtExceptionHandler(),
            )

            // Simulasi crash: panggil handler LANGSUNG dengan Throwable buatan.
            // TIDAK melempar sungguhan — proses test tidak dimatikan.
            installed.uncaughtException(
                Thread.currentThread(),
                RuntimeException("simulasi uncaught"),
            )

            assertTrue("file crash harus tertulis saat handler dipanggil", file.exists())
            assertTrue(file.readText().contains("simulasi uncaught"))
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test
    fun `installUncaughtHandler forwards to the previous handler`() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val forwarded = mutableListOf<Throwable>()
        val recordingPrevious = Thread.UncaughtExceptionHandler { _, t -> forwarded += t }
        Thread.setDefaultUncaughtExceptionHandler(recordingPrevious)
        try {
            val installed = CrashReporter.installUncaughtHandler { /* tulis diabaikan di test ini */ }
            val boom = RuntimeException("simulasi forward")

            installed.uncaughtException(Thread.currentThread(), boom)

            assertEquals(
                "handler lama harus tetap dipanggil setelah tulis file",
                listOf(boom),
                forwarded,
            )
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
    }

    @Test
    fun `readLastCrash returns written report`() {
        val file = crashFile()
        CrashReporter.writeCrashReport(file, RuntimeException("simulasi crash untuk dibaca"))

        val text = CrashReporter.readLastCrash(file)

        assertNotNull("file yang ada isinya harus terbaca", text)
        assertTrue(text!!.contains("simulasi crash untuk dibaca"))
        assertEquals("isi yang dibaca harus sama dengan isi file", file.readText(), text)
    }

    @Test
    fun `readLastCrash returns exact content written directly`() {
        val file = crashFile()
        val dummy = "=== MOBIUS CRASH ===\ncontoh laporan dummy\n"
        file.writeText(dummy)

        assertEquals("isi dummy harus dibaca apa adanya", dummy, CrashReporter.readLastCrash(file))
    }

    @Test
    fun `readLastCrash returns null when file does not exist`() {
        assertNull(
            "file yang tidak ada harus menghasilkan null",
            CrashReporter.readLastCrash(crashFile()),
        )
    }

    @Test
    fun `readLastCrash returns null for empty or blank file`() {
        val file = crashFile()
        file.writeText("")
        assertNull("file kosong harus menghasilkan null", CrashReporter.readLastCrash(file))

        file.writeText("   \n\t  \n")
        assertNull("file blank harus menghasilkan null", CrashReporter.readLastCrash(file))
    }

    @Test
    fun `coroutineHandler writes file when handleException is called`() {
        val file = crashFile()
        val handler: CoroutineExceptionHandler = CrashReporter.coroutineHandler { throwable ->
            CrashReporter.writeCrashReport(file, throwable, source = "coroutine")
        }

        // Simulasi exception yang lolos dari worker coroutine: panggil
        // handleException langsung — TANPA menjalankan coroutine sungguhan.
        handler.handleException(
            EmptyCoroutineContext,
            IllegalStateException("simulasi coroutine crash"),
        )

        assertTrue("file crash harus tertulis dari coroutine handler", file.exists())
        val text = file.readText()
        assertTrue(text.contains("source: coroutine"))
        assertTrue(text.contains("simulasi coroutine crash"))
    }
}
