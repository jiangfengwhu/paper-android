package com.example.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import com.example.data.local.JournalEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PaperTemplate
import com.example.ui.space.SpaceScreen
import com.example.ui.space.StudioSettingsSheet
import com.example.ui.theme.InkPaperTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class BrandCopyAndStringResourcesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun resolveAppMainDir(): File {
        val candidates = listOf(
            File("src/main"),
            File("app/src/main")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Unable to locate app/src/main from ${File(".").absolutePath}")
    }

    @Test
    fun mainSources_containNoPaperStoreOrBareRewindRedoLabels() {
        val mainDir = resolveAppMainDir()
        val javaDir = File(mainDir, "java")
        val ktFiles = javaDir.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        assertTrue("Expected Kotlin source files under $javaDir", ktFiles.isNotEmpty())

        val paperStoreHits = mutableListOf<String>()
        val mixedRewindSettingHits = mutableListOf<String>()
        val bareRewindRedoHits = mutableListOf<String>()

        for (file in ktFiles) {
            val content = file.readText()
            if (content.contains("Paper Store")) {
                paperStoreHits += file.name
            }
            if (content.contains("（Rewind）") || content.contains("(Rewind)")) {
                mixedRewindSettingHits += file.name
            }
            if (content.contains("\"REWIND\"") || content.contains("\"REDO\"")) {
                bareRewindRedoHits += file.name
            }
        }

        assertTrue("Found legacy 'Paper Store' literal in: $paperStoreHits", paperStoreHits.isEmpty())
        assertTrue("Found mixed-language '(Rewind)' literal in: $mixedRewindSettingHits", mixedRewindSettingHits.isEmpty())
        assertTrue("Found bare \"REWIND\" or \"REDO\" literal in: $bareRewindRedoHits", bareRewindRedoHits.isEmpty())
    }

    @Test
    fun stringsXml_coreResourceKeysAreReferencedInKotlinCode() {
        val mainDir = resolveAppMainDir()
        val stringsXml = File(mainDir, "res/values/strings.xml").readText()
        val declaredKeys = Regex("""<string\s+name="([^"]+)"""")
            .findAll(stringsXml)
            .map { it.groupValues[1] }
            .toList()
        assertTrue("strings.xml should declare >= 25 keys", declaredKeys.size >= 25)

        val allKotlinSource = File(mainDir, "java")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        val unreferenced = declaredKeys.filterNot { key ->
            allKotlinSource.contains("R.string.$key")
        }
        assertTrue(
            "All strings.xml keys should be wired in Kotlin code, unreferenced: $unreferenced",
            unreferenced.isEmpty()
        )
    }

    @Test
    fun legacySpaceScreen_displaysInkPaperBrandFromStringResourceInsteadOfPaperStore() {
        val journal = JournalEntity(
            id = "j_brand",
            title = "日常手帐",
            coverType = "BUILTIN",
            coverValue = "cloth_espresso",
            defaultTemplate = PaperTemplate.PURE_WHITE.name,
            sortOrder = 0,
            createdAt = 1000L,
            updatedAt = 2000L
        )
        composeRule.setContent {
            InkPaperTheme {
                SpaceScreen(
                    journals = listOf(journal),
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(journal.id to 2),
                    settings = StudioSettings(),
                    onOpenJournal = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> }
                )
            }
        }

        composeRule.onNodeWithText("InkPaper").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("Paper Store").fetchSemanticsNodes().size)
    }

    @Test
    fun studioSettingsSheet_usesUnifiedChineseRewindTerminology() {
        composeRule.setContent {
            InkPaperTheme {
                StudioSettingsSheet(
                    settings = StudioSettings(),
                    onTogglePalmRejection = {},
                    onToggleRewind = {},
                    onToggleSmartShape = {},
                    onToggleBarrelEraser = {},
                    onSelectStylusPreset = {},
                    onTriggerBackupExport = {},
                    onTriggerBackupImport = {},
                    onUploadWebDav = { _, _, _ -> },
                    onDownloadWebDav = { _, _, _ -> },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithText("双指画圈时光倒流").assertIsDisplayed()
        assertFalse(
            "Mixed English '(Rewind)' should not appear in settings",
            composeRule.onAllNodesWithText("Rewind", substring = true).fetchSemanticsNodes().isNotEmpty()
        )
    }
}
