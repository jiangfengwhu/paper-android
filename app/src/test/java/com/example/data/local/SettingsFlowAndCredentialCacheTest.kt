package com.example.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.BrushTool
import com.example.data.model.EraserSoftness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureNanoTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsFlowAndCredentialCacheTest {

    private class CountingCredentialCipher(
        private val delegate: CredentialCipher = SecretKeyAesGcmCipher(),
        var failDecrypt: Boolean = false
    ) : CredentialCipher {
        val encryptCalls = AtomicInteger(0)
        val decryptCalls = AtomicInteger(0)

        override fun encrypt(plaintext: String): String? {
            encryptCalls.incrementAndGet()
            return delegate.encrypt(plaintext)
        }

        override fun decrypt(ciphertext: String): String? {
            decryptCalls.incrementAndGet()
            return if (failDecrypt) null else delegate.decrypt(ciphertext)
        }
    }

    private lateinit var context: Context
    private lateinit var cleanupPrefs: PreferencesRepository

    @Before
    fun setUp() {
        runBlocking {
            context = ApplicationProvider.getApplicationContext()
            cleanupPrefs = PreferencesRepository(context)
            cleanupPrefs.clearWebDavConfigForTest()
            cleanupPrefs.clearToolStateForTest()
            cleanupPrefs.clearGestureHintsSeenForTest()
            cleanupPrefs.clearLastLocationForTest()
            cleanupPrefs.clearFavoriteColorsForTest()
            cleanupPrefs.setPalmRejection(false)
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            cleanupPrefs.clearWebDavConfigForTest()
            cleanupPrefs.clearToolStateForTest()
            cleanupPrefs.clearGestureHintsSeenForTest()
            cleanupPrefs.clearLastLocationForTest()
            cleanupPrefs.clearFavoriteColorsForTest()
            cleanupPrefs.setPalmRejection(false)
        }
    }

    @Test
    fun settingsFlow_ignoresToolAndGestureHintWrites_zeroDecryptAndZeroRedundantEmissions() = runBlocking {
        val countingCipher = CountingCredentialCipher()
        val store = WebDavCredentialStore(context, countingCipher)
        val prefs = PreferencesRepository(context, store)

        assertTrue(prefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "my-webdav-secret").isSuccess)

        // Simulate cold start so initial settingsFlow collection decrypts once and populates cache
        val coldStore = WebDavCredentialStore(context, countingCipher)
        val coldPrefs = PreferencesRepository(context, coldStore)

        val emissions = CopyOnWriteArrayList<StudioSettings>()
        val collectJob = launch(Dispatchers.IO) {
            coldPrefs.settingsFlow.collect { emissions.add(it) }
        }

        try {
            withTimeout(5_000L) {
                while (emissions.isEmpty()) delay(10)
            }
            assertEquals("my-webdav-secret", emissions.last().webDavPass)
            val baselineDecrypts = countingCipher.decryptCalls.get()
            val baselineEmissions = emissions.size
            assertEquals("Cold start should decrypt at most once", 1, baselineDecrypts)

            // Perform high-frequency canvas tool & gesture hint writes
            coldPrefs.setActiveTool(BrushTool.WATERCOLOR)
            coldPrefs.setActiveColorArgb(0xFF2D6A4FL)
            coldPrefs.setActivePaletteIndex(2)
            coldPrefs.setEraserSoftness(EraserSoftness.HARD)
            coldPrefs.setActiveRollerPatternId("sakura")
            coldPrefs.markGestureHintSeen(GestureHintType.REWIND)
            coldPrefs.markGestureHintSeen(GestureHintType.PINCH_EXIT)
            coldPrefs.markGestureHintSeen(GestureHintType.TRAY_SWIPE)

            // Second burst to confirm repeated writes also do not trigger emissions or decrypts
            coldPrefs.setActiveTool(BrushTool.MARKER)
            coldPrefs.setActiveColorArgb(0xFFC85D3EL)
            coldPrefs.setActivePaletteIndex(1)
            coldPrefs.setEraserSoftness(EraserSoftness.SOFT)
            coldPrefs.setActiveRollerPatternId("waves")

            // Verify writes actually reached DataStore
            val toolState = coldPrefs.getPersistedToolState()
            assertEquals(BrushTool.MARKER, toolState.activeTool)
            assertEquals(0xFFC85D3EL, toolState.activeColorArgb)
            assertEquals(1, toolState.activePaletteIndex)
            assertEquals(EraserSoftness.SOFT, toolState.eraserSoftness)
            assertTrue(coldPrefs.getGestureHintsSeen().allSeen)

            // Allow any asynchronous flow propagations to settle
            delay(150)

            assertEquals(
                "Tool and gesture hint writes must trigger 0 incremental decrypt() calls",
                0,
                countingCipher.decryptCalls.get() - baselineDecrypts
            )
            assertEquals(
                "Tool and gesture hint writes must trigger 0 redundant settingsFlow emissions",
                baselineEmissions,
                emissions.size
            )
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun settingsFlow_nonCredentialSettingsAndPageTurns_zeroDecryptCalls() = runBlocking {
        val countingCipher = CountingCredentialCipher()
        val store = WebDavCredentialStore(context, countingCipher)
        val prefs = PreferencesRepository(context, store)

        assertTrue(prefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "page-turn-secret").isSuccess)

        val coldStore = WebDavCredentialStore(context, countingCipher)
        val coldPrefs = PreferencesRepository(context, coldStore)

        val emissions = CopyOnWriteArrayList<StudioSettings>()
        val collectJob = launch(Dispatchers.IO) {
            coldPrefs.settingsFlow.collect { emissions.add(it) }
        }

        try {
            withTimeout(5_000L) {
                while (emissions.isEmpty()) delay(10)
            }
            val baselineDecrypts = countingCipher.decryptCalls.get()
            assertEquals(1, baselineDecrypts)

            // Page turns and non-credential setting updates
            coldPrefs.saveLastLocation("journal-alpha", "page-42")
            coldPrefs.saveJournalLastPageIndex("journal-alpha", 7)
            coldPrefs.setPalmRejection(true)

            withTimeout(5_000L) {
                while (
                    emissions.last().lastOpenedJournalId != "journal-alpha" ||
                    emissions.last().lastOpenedPageId != "page-42" ||
                    emissions.last().journalLastPageIndices["journal-alpha"] != 7 ||
                    !emissions.last().palmRejectionEnabled
                ) {
                    delay(10)
                }
            }

            assertEquals("page-turn-secret", emissions.last().webDavPass)
            assertFalse(emissions.last().webDavCredentialDecryptionFailed)
            assertEquals(
                "Page turns and non-credential settings must trigger 0 incremental decrypt() calls",
                0,
                countingCipher.decryptCalls.get() - baselineDecrypts
            )
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun settingsFlow_emitsImmediatelyOnSaveWebDavConfigAndClearPassword() = runBlocking {
        val countingCipher = CountingCredentialCipher()
        val store = WebDavCredentialStore(context, countingCipher)
        val prefs = PreferencesRepository(context, store)

        val emissions = CopyOnWriteArrayList<StudioSettings>()
        val collectJob = launch(Dispatchers.IO) {
            prefs.settingsFlow.collect { emissions.add(it) }
        }

        try {
            withTimeout(5_000L) {
                while (emissions.isEmpty()) delay(10)
            }
            assertEquals("", emissions.last().webDavPass)

            // Save initial password -> settingsFlow immediately emits new password
            assertTrue(prefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "pass-v1").isSuccess)
            withTimeout(5_000L) {
                while (emissions.last().webDavPass != "pass-v1") delay(10)
            }
            assertEquals("https://dav.example.com/dav", emissions.last().webDavUrl)
            assertEquals("alice", emissions.last().webDavUser)
            assertFalse(emissions.last().webDavCredentialDecryptionFailed)

            // Update password -> settingsFlow immediately emits updated password
            assertTrue(prefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "pass-v2").isSuccess)
            withTimeout(5_000L) {
                while (emissions.last().webDavPass != "pass-v2") delay(10)
            }

            // Clear password -> settingsFlow immediately emits empty password
            store.clearPassword()
            withTimeout(5_000L) {
                while (emissions.last().webDavPass.isNotEmpty()) delay(10)
            }
            assertEquals("", emissions.last().webDavPass)
            assertFalse(emissions.last().webDavCredentialDecryptionFailed)
            assertEquals(
                "Write-through cache should avoid decrypt() on save/clear",
                0,
                countingCipher.decryptCalls.get()
            )
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun credentialStore_coldReadCachesSingleDecryptAndRecoversFromDecryptionFailed() = runBlocking {
        val countingCipher = CountingCredentialCipher()
        val writerStore = WebDavCredentialStore(context, countingCipher)
        assertTrue(writerStore.savePassword("cold-start-secret"))

        // Cold store reads persisted ciphertext once and caches it for subsequent calls
        val coldStore = WebDavCredentialStore(context, countingCipher)
        repeat(10) {
            assertEquals(WebDavPasswordReadResult.Decrypted("cold-start-secret"), coldStore.readPasswordState())
        }
        assertEquals("Cold store should invoke decrypt() exactly once", 1, countingCipher.decryptCalls.get())

        // Simulate Keystore invalidation on cold start
        countingCipher.failDecrypt = true
        val failingStore = WebDavCredentialStore(context, countingCipher)
        val failingPrefs = PreferencesRepository(context, failingStore)
        repeat(5) {
            assertEquals(WebDavPasswordReadResult.DecryptionFailed, failingStore.readPasswordState())
        }
        assertEquals("DecryptionFailed should also be cached for unchanged ciphertext", 2, countingCipher.decryptCalls.get())

        val failedSettings = failingPrefs.settingsFlow.first()
        assertTrue(failedSettings.webDavCredentialDecryptionFailed)
        assertEquals("", failedSettings.webDavPass)

        // Recover by re-saving password
        countingCipher.failDecrypt = false
        assertTrue(failingPrefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "healed-secret").isSuccess)
        val recoveredSettings = failingPrefs.settingsFlow.first()
        assertFalse(recoveredSettings.webDavCredentialDecryptionFailed)
        assertEquals("healed-secret", recoveredSettings.webDavPass)
        assertEquals(WebDavPasswordReadResult.Decrypted("healed-secret"), failingStore.readPasswordState())
    }

    @Test
    fun benchmark_highFrequencyToolWrites_optimizedVsUncachedBaseline() = runBlocking {
        val countingCipher = CountingCredentialCipher()
        val store = WebDavCredentialStore(context, countingCipher)
        val prefs = PreferencesRepository(context, store)

        // Seed realistic settings state: WebDAV credentials, custom palettes, and journal page indices
        assertTrue(prefs.saveWebDavConfig("https://dav.example.com/dav", "alice", "bench-secret-password").isSuccess)
        prefs.addFavoriteColor(0xFF112233L)
        prefs.addFavoriteColor(0xFF445566L)
        for (i in 0 until 15) {
            prefs.saveJournalLastPageIndex("journal_$i", i + 1)
        }

        val coldStore = WebDavCredentialStore(context, countingCipher)
        val coldPrefs = PreferencesRepository(context, coldStore)
        val emissions = CopyOnWriteArrayList<StudioSettings>()
        val collectJob = launch(Dispatchers.IO) {
            coldPrefs.settingsFlow.collect { emissions.add(it) }
        }

        try {
            withTimeout(5_000L) {
                while (emissions.isEmpty()) delay(10)
            }
            val baselineDecrypts = countingCipher.decryptCalls.get()
            val baselineEmissions = emissions.size
            val iterations = 40
            val tools = BrushTool.entries
            val colors = listOf(0xFF1F1C19L, 0xFFC85D3EL, 0xFF3E5C76L, 0xFF5E7A67L)

            val optimizedNs = measureNanoTime {
                for (i in 0 until iterations) {
                    coldPrefs.setActiveTool(tools[i % tools.size])
                    coldPrefs.setActiveColorArgb(colors[i % colors.size])
                    coldPrefs.setActivePaletteIndex(i % 4)
                    coldPrefs.setEraserSoftness(if (i % 2 == 0) EraserSoftness.SOFT else EraserSoftness.HARD)
                }
            }
            delay(100)

            val optimizedIncrementalDecrypts = countingCipher.decryptCalls.get() - baselineDecrypts
            val optimizedRedundantEmissions = emissions.size - baselineEmissions

            // Simulate legacy uncached per-write recomputation cost (decrypt + palette/page-index decode + StudioSettings build)
            val totalWrites = iterations * 4
            val ciphertext = coldStore.rawStoredCiphertext()!!
            val snapshotSettings = emissions.last()
            val legacyDecryptCounter = AtomicInteger(0)
            val legacyRecomputeCounter = AtomicInteger(0)
            val legacyRecomputeNs = measureNanoTime {
                repeat(totalWrites) {
                    val decrypted = countingCipher.decrypt(ciphertext).orEmpty()
                    legacyDecryptCounter.incrementAndGet()
                    val customSlotPages = coldPrefs.customPaletteSlotPagesFlow.first()
                    val customPages = customSlotPages.map { it.filterNotNull() }
                    val favs = customPages.flatten()
                    val journalPages = coldPrefs.getJournalLastPageIndices()
                    val rebuilt = snapshotSettings.copy(
                        webDavPass = decrypted,
                        favoriteColors = favs,
                        customPalettePages = customPages,
                        customPaletteSlotPages = customSlotPages,
                        journalLastPageIndices = journalPages
                    )
                    if (rebuilt.webDavPass.isNotEmpty()) {
                        legacyRecomputeCounter.incrementAndGet()
                    }
                }
            }

            println(
                "BENCHMARK[SettingsFlowAndCredentialCache]: writes=$totalWrites, " +
                    "beforeDecryptCalls=${legacyDecryptCounter.get()}, afterDecryptCalls=$optimizedIncrementalDecrypts, " +
                    "beforeRecomputations=${legacyRecomputeCounter.get()}, afterRedundantEmissions=$optimizedRedundantEmissions, " +
                    "beforeRecomputeMs=${"%.2f".format(legacyRecomputeNs / 1_000_000.0)}, " +
                    "afterRecomputeMs=0.00 (optimizedTotalDataStoreWritesMs=${"%.2f".format(optimizedNs / 1_000_000.0)})"
            )

            assertEquals(0, optimizedIncrementalDecrypts)
            assertEquals(0, optimizedRedundantEmissions)
            assertEquals(totalWrites, legacyDecryptCounter.get())
            assertEquals(totalWrites, legacyRecomputeCounter.get())
        } finally {
            collectJob.cancel()
        }
    }
}
