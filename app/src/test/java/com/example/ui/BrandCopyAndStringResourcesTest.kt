package com.example.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.R
import com.example.data.local.JournalEntity
import com.example.data.local.StudioSettings
import com.example.data.model.PaperTemplate
import com.example.engine3d.SceneHudSnapshot
import com.example.ui.components.StudioSettingsSheet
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
import java.util.Locale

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
        val manifestXml = File(mainDir, "AndroidManifest.xml").readText()

        val unreferenced = declaredKeys.filterNot { key ->
            allKotlinSource.contains("R.string.$key") || manifestXml.contains("@string/$key")
        }
        assertTrue(
            "All strings.xml keys should be wired in Kotlin code or AndroidManifest, unreferenced: $unreferenced",
            unreferenced.isEmpty()
        )
    }

    @Test
    fun spaceHudOverlay_usesInkPaperAppNameResourceAndNeverDisplaysPaperStore() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("InkPaper", context.getString(R.string.app_name))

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
                SpaceHudOverlay(
                    hud = SceneHudSnapshot(
                        focusedJournalId = journal.id,
                        openProgress = 0f
                    ),
                    journals = listOf(journal),
                    trashedJournals = emptyList(),
                    journalPageCounts = mapOf(journal.id to 2),
                    settings = StudioSettings(),
                    onSelectJournalFromSearch = {},
                    onOpenFocusedJournalGrid = {},
                    onOpenPageDirect = { _, _ -> },
                    onCreateJournal = { _, _, _, _ -> },
                    onCreatePageWithPhotoInJournal = { _, _ -> },
                    onCreatePageWithNoteInJournal = { _, _, _ -> },
                    onUpdateJournal = { _, _, _, _ -> },
                    onDuplicateJournal = {},
                    onExportJournalPdf = { _, _ -> },
                    onMoveJournalOrder = { _, _ -> },
                    onTrashJournal = {},
                    onRestoreJournal = {},
                    onPermanentDeleteJournal = {},
                    onImportCustomCover = { _, _ -> },
                    onReportSafeAreaRatios = { _, _ -> },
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

        composeRule.onNodeWithText("日常手帐").assertIsDisplayed()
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

    @Test
    fun managedUiSources_containNoHardcodedChineseStringLiterals() {
        val mainDir = resolveAppMainDir()
        val violations = mutableListOf<String>()
        val cjkRegex = Regex("""[\u4E00-\u9FFF]""")

        for (relativePath in MANAGED_UI_SOURCE_FILES) {
            val file = File(mainDir, relativePath)
            assertTrue("Managed UI file should exist: $relativePath", file.isFile)
            val literals = extractKotlinStringLiterals(file.readText())
            for ((lineNumber, literal) in literals) {
                if (cjkRegex.containsMatchIn(literal)) {
                    violations += "$relativePath:$lineNumber -> $literal"
                }
            }
        }

        assertTrue(
            "Found hardcoded Chinese string literals in managed UI files:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun managedUiSources_containNoStringResourceConcatenation() {
        val mainDir = resolveAppMainDir()
        val violations = mutableListOf<String>()
        val directConcatPatterns = listOf(
            Regex("""stringResource\s*\([^)]*\)\s*\+"""),
            Regex("""\+\s*stringResource\s*\("""),
            Regex("""\$\{\s*stringResource\s*\(""")
        )
        val assignedResourceRegex = Regex("""\bval\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*stringResource\s*\(""")

        for (relativePath in MANAGED_UI_SOURCE_FILES) {
            val file = File(mainDir, relativePath)
            assertTrue("Managed UI file should exist: $relativePath", file.isFile)
            val stripped = stripKotlinComments(file.readText())
            val lines = stripped.lines()

            lines.forEachIndexed { idx, line ->
                if (directConcatPatterns.any { it.containsMatchIn(line) }) {
                    violations += "$relativePath:${idx + 1} -> ${line.trim()}"
                }
            }

            // Also guard against `val x = stringResource(...); "$x..."` or `x + "..."`
            val resourceVars = assignedResourceRegex.findAll(stripped)
                .map { it.groupValues[1] }
                .toSet()
            for (varName in resourceVars) {
                val concatVarRegex = Regex("""\b$varName\s*\+|\+\s*$varName\b""")
                val interpolatedWithLiteralRegex = Regex(
                    """"[^"]*\$$varName\b[^"]+"|"[^"]+\$$varName\b[^"]*"|"[^"]*\$\{\s*$varName\s*\}[^"]+"|"[^"]+\$\{\s*$varName\s*\}[^"]*""""
                )
                lines.forEachIndexed { idx, line ->
                    if (concatVarRegex.containsMatchIn(line) || interpolatedWithLiteralRegex.containsMatchIn(line)) {
                        violations += "$relativePath:${idx + 1} (var $varName) -> ${line.trim()}"
                    }
                }
            }
        }

        assertTrue(
            "Found forbidden stringResource concatenation in managed UI files:\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun managedUiSourcesAndStringsXml_enforceUnifiedTerminology() {
        val mainDir = resolveAppMainDir()
        val deprecatedTerms = listOf("手帐", "画册")
        val violations = mutableListOf<String>()

        val stringsXml = File(mainDir, "res/values/strings.xml").readText()
        val entryRegex = Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        for (match in entryRegex.findAll(stringsXml)) {
            val key = match.groupValues[1]
            val value = match.groupValues[2]
            for (term in deprecatedTerms) {
                if (value.contains(term)) {
                    violations += "strings.xml:$key contains deprecated term '$term': $value"
                }
            }
        }

        for (relativePath in MANAGED_UI_SOURCE_FILES) {
            val file = File(mainDir, relativePath)
            assertTrue("Managed UI file should exist: $relativePath", file.isFile)
            val literals = extractKotlinStringLiterals(file.readText())
            for ((lineNumber, literal) in literals) {
                for (term in deprecatedTerms) {
                    if (literal.contains(term)) {
                        violations += "$relativePath:$lineNumber contains deprecated term '$term': $literal"
                    }
                }
            }
        }

        assertTrue(
            "Deprecated terminology ('手帐'/'画册') must be unified to '笔记本'/'画页':\n${violations.joinToString("\n")}",
            violations.isEmpty()
        )
    }

    @Test
    fun stringsXml_allFormatStringsHaveValidPlaceholders() {
        val mainDir = resolveAppMainDir()
        val stringsXml = File(mainDir, "res/values/strings.xml").readText()
        val entryRegex = Regex("""<string\s+name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)
        val specifierRegex = Regex("""%(?:(\d+)\$)?([-#+ 0,(]*\d*(?:\.\d+)?)([a-zA-Z%])""")
        val errors = mutableListOf<String>()

        for (match in entryRegex.findAll(stringsXml)) {
            val key = match.groupValues[1]
            val rawValue = match.groupValues[2]
                .replace("&amp;", "&")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("\\'", "'")
                .replace("\\\"", "\"")
                .replace("\\n", "\n")

            if (!rawValue.contains('%')) continue

            val matches = specifierRegex.findAll(rawValue).toList()
            val coveredPercentIndices = matches.flatMap { it.range }.toSet()
            rawValue.forEachIndexed { index, ch ->
                if (ch == '%' && index !in coveredPercentIndices) {
                    errors += "$key has unescaped or malformed '%' at index $index in \"$rawValue\""
                }
            }

            val argTypesByPosition = mutableMapOf<Int, Char>()
            var sequentialIndex = 1
            for (spec in matches) {
                val conversion = spec.groupValues[3].single()
                if (conversion == '%') continue
                val pos = spec.groupValues[1].toIntOrNull() ?: sequentialIndex++
                val existing = argTypesByPosition[pos]
                if (existing != null && existing != conversion) {
                    errors += "$key has conflicting placeholder types for arg $pos: %$existing vs %$conversion"
                } else {
                    argTypesByPosition[pos] = conversion
                }
            }

            if (argTypesByPosition.isNotEmpty()) {
                val maxPos = argTypesByPosition.keys.max()
                val args = Array<Any>(maxPos) { idx ->
                    when (argTypesByPosition[idx + 1]) {
                        'd', 'x', 'X', 'o' -> 42
                        'f', 'e', 'E', 'g', 'G' -> 3.14f
                        'b', 'B' -> true
                        'c', 'C' -> 'A'
                        else -> "示例"
                    }
                }
                try {
                    String.format(Locale.CHINA, rawValue, *args)
                } catch (e: Exception) {
                    errors += "$key failed String.format: ${e.javaClass.simpleName}: ${e.message}"
                }
            }
        }

        assertTrue(
            "Invalid format placeholders in strings.xml:\n${errors.joinToString("\n")}",
            errors.isEmpty()
        )

        // Spot-check key parameterized Android string resources via Context.getString
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("回收站（3）", context.getString(R.string.shelf_recycle_bin_count, 3))
        assertEquals(
            "手写笔防误触模式",
            context.getString(R.string.settings_stylus_palm_rejection, context.getString(R.string.action_palm_rejection))
        )
        assertEquals("已选 2/5 页", context.getString(R.string.pages_counter_selected, 2, 5))
        assertEquals("第 1 / 5 页", context.getString(R.string.pages_counter_current, 1, 5))
        assertEquals("删除 2 张画页", context.getString(R.string.pages_batch_delete_title, 2))
        assertEquals(
            "待导入笔记本：2 本，画页：8 页，检测到冲突：3 项（笔记本 1 本 / 画页 2 页）。",
            context.getString(R.string.backup_restore_summary, 2, 8, 3, 1, 2)
        )
    }

    private fun stripKotlinComments(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var inLineComment = false
        var inBlockComment = false
        var inString = false
        var inRawString = false

        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'

            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append('\n')
                    }
                    i++
                }
                inBlockComment -> {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        i += 2
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inRawString -> {
                    if (c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"') {
                        inRawString = false
                        out.append("\"\"\"")
                        i += 3
                    } else {
                        out.append(c)
                        i++
                    }
                }
                inString -> {
                    if (c == '\\' && i + 1 < source.length) {
                        out.append(c).append(next)
                        i += 2
                    } else {
                        if (c == '"') inString = false
                        out.append(c)
                        i++
                    }
                }
                else -> {
                    if (c == '/' && next == '/') {
                        inLineComment = true
                        i += 2
                    } else if (c == '/' && next == '*') {
                        inBlockComment = true
                        i += 2
                    } else if (c == '"' && i + 2 < source.length && source[i + 1] == '"' && source[i + 2] == '"') {
                        inRawString = true
                        out.append("\"\"\"")
                        i += 3
                    } else if (c == '"') {
                        inString = true
                        out.append(c)
                        i++
                    } else {
                        out.append(c)
                        i++
                    }
                }
            }
        }
        return out.toString()
    }

    private fun extractKotlinStringLiterals(source: String): List<Pair<Int, String>> {
        val stripped = stripKotlinComments(source)
        val results = mutableListOf<Pair<Int, String>>()
        var i = 0
        var line = 1
        while (i < stripped.length) {
            val c = stripped[i]
            if (c == '\n') {
                line++
                i++
                continue
            }
            if (c == '"' && i + 2 < stripped.length && stripped[i + 1] == '"' && stripped[i + 2] == '"') {
                val startLine = line
                i += 3
                val sb = StringBuilder()
                while (i < stripped.length) {
                    if (stripped[i] == '"' && i + 2 < stripped.length && stripped[i + 1] == '"' && stripped[i + 2] == '"') {
                        i += 3
                        break
                    }
                    if (stripped[i] == '\n') line++
                    sb.append(stripped[i])
                    i++
                }
                results += startLine to sb.toString()
            } else if (c == '"') {
                val startLine = line
                i++
                val sb = StringBuilder()
                while (i < stripped.length) {
                    val ch = stripped[i]
                    if (ch == '\\' && i + 1 < stripped.length) {
                        sb.append(ch).append(stripped[i + 1])
                        i += 2
                    } else if (ch == '"') {
                        i++
                        break
                    } else {
                        if (ch == '\n') line++
                        sb.append(ch)
                        i++
                    }
                }
                results += startLine to sb.toString()
            } else {
                i++
            }
        }
        return results
    }

    companion object {
        private val MANAGED_UI_SOURCE_FILES = listOf(
            "java/com/example/MainActivity.kt",
            "java/com/example/ui/Unified3DHudOverlays.kt",
            "java/com/example/ui/canvas/CanvasScreen.kt",
            "java/com/example/ui/canvas/ColorMixerSheet.kt",
            "java/com/example/ui/canvas/PhysicalToolTray.kt",
            "java/com/example/ui/components/GlobalSearchDialog.kt",
            "java/com/example/ui/components/JournalCoverStudioSheet.kt",
            "java/com/example/ui/components/PageActionDropdown.kt",
            "java/com/example/ui/components/SafeCameraCapture.kt",
            "java/com/example/ui/components/StudioSettingsSheet.kt"
        )
    }
}
