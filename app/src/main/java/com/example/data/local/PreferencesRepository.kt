package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.data.model.BrushTool
import com.example.data.model.EraserSoftness
import com.example.data.model.PaletteCatalog
import com.example.data.model.StylusPreset
import com.example.engine.RollerPattern
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.WeakHashMap

private val studioDataStores = WeakHashMap<Context, DataStore<Preferences>>()

private fun getStudioDataStore(context: Context): DataStore<Preferences> {
    val appContext = context.applicationContext ?: context
    return synchronized(studioDataStores) {
        studioDataStores.getOrPut(appContext) {
            PreferenceDataStoreFactory.create(
                produceFile = { appContext.preferencesDataStoreFile("inkpaper_studio_prefs") }
            )
        }
    }
}

const val CUSTOM_PALETTE_SLOTS_PER_PAGE = 8

internal val DEFAULT_FAVORITE_COLORS: List<Long> = listOf(
    0xFFC85D3EL,
    0xFF5E7A67L,
    0xFF3E5C76L,
    0xFFE6A74FL,
    0xFF2C2A29L
)

internal fun defaultCustomPalettePages(colors: List<Long>): List<List<Long>> {
    if (colors.isEmpty()) return listOf(emptyList())
    return colors.chunked(CUSTOM_PALETTE_SLOTS_PER_PAGE)
}

internal val DEFAULT_ACTIVE_COLOR_ARGB: Long = PaletteCatalog.curatedGroups[0].colors[0]

data class PersistedToolState(
    val activeTool: BrushTool = BrushTool.FOUNTAIN_PEN,
    val activeColorArgb: Long = DEFAULT_ACTIVE_COLOR_ARGB,
    val activePaletteIndex: Int = 0,
    val eraserSoftness: EraserSoftness = EraserSoftness.SOFT
)

enum class GestureHintType {
    REWIND,
    PINCH_EXIT,
    TRAY_SWIPE
}

data class GestureHintsSeen(
    val rewindSeen: Boolean = false,
    val pinchExitSeen: Boolean = false,
    val traySwipeSeen: Boolean = false
) {
    fun isSeen(hint: GestureHintType): Boolean = when (hint) {
        GestureHintType.REWIND -> rewindSeen
        GestureHintType.PINCH_EXIT -> pinchExitSeen
        GestureHintType.TRAY_SWIPE -> traySwipeSeen
    }

    fun markSeen(hint: GestureHintType): GestureHintsSeen = when (hint) {
        GestureHintType.REWIND -> copy(rewindSeen = true)
        GestureHintType.PINCH_EXIT -> copy(pinchExitSeen = true)
        GestureHintType.TRAY_SWIPE -> copy(traySwipeSeen = true)
    }

    val allSeen: Boolean
        get() = rewindSeen && pinchExitSeen && traySwipeSeen
}

internal fun sanitizePersistedColorArgb(raw: Long?): Long {
    if (raw == null) return DEFAULT_ACTIVE_COLOR_ARGB
    return if (raw in 0x01000000L..0xFFFFFFFFL) raw else DEFAULT_ACTIVE_COLOR_ARGB
}

data class StudioSettings(
    val palmRejectionEnabled: Boolean = false,
    val rewindGestureEnabled: Boolean = true,
    val smartShapeEnabled: Boolean = true,
    val defaultPaperGrain: Boolean = true,
    val stylusBarrelEraser: Boolean = true,
    val stylusPreset: StylusPreset = StylusPreset.STANDARD,
    val favoriteColors: List<Long> = DEFAULT_FAVORITE_COLORS,
    val customPalettePages: List<List<Long>> = defaultCustomPalettePages(favoriteColors),
    val webDavUrl: String = "",
    val webDavUser: String = "",
    val webDavPass: String = "",
    val lastWebDavSyncAt: Long = 0L,
    val lastOpenedJournalId: String = "",
    val lastOpenedPageId: String = "",
    val journalLastPageIndices: Map<String, Int> = emptyMap()
)

class PreferencesRepository(
    private val context: Context,
    internal val credentialStore: WebDavCredentialStore = WebDavCredentialStore(context)
) {

    private val dataStore: DataStore<Preferences>
        get() = getStudioDataStore(context)

    internal object Keys {
        val PALM_REJECTION = booleanPreferencesKey("palm_rejection")
        val REWIND_GESTURE = booleanPreferencesKey("rewind_gesture")
        val SMART_SHAPE = booleanPreferencesKey("smart_shape")
        val PAPER_GRAIN = booleanPreferencesKey("paper_grain")
        val BARREL_ERASER = booleanPreferencesKey("barrel_eraser")
        val STYLUS_PRESET = stringPreferencesKey("stylus_preset")
        val FAVORITE_COLORS = stringPreferencesKey("favorite_colors")
        val CUSTOM_PALETTE_PAGES = stringPreferencesKey("custom_palette_pages_v1")
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val LEGACY_WEBDAV_PASS = stringPreferencesKey("webdav_pass")
        val LAST_WEBDAV_SYNC_AT = longPreferencesKey("last_webdav_sync_at")
        val LAST_WEBDAV_SYNC_TOKEN = stringPreferencesKey("last_webdav_sync_token")
        val LAST_WEBDAV_SYNC_URL = stringPreferencesKey("last_webdav_sync_url")
        val LAST_JOURNAL_ID = stringPreferencesKey("last_journal_id")
        val LAST_PAGE_ID = stringPreferencesKey("last_page_id")
        val JOURNAL_LAST_PAGES = stringPreferencesKey("journal_last_pages_v1")
        val INITIAL_SEED_COMPLETED = booleanPreferencesKey("initial_seed_completed_v1")
        val SHOWCASE_SEEDED = booleanPreferencesKey("showcase_journal_seeded_v1")
        val ACTIVE_TOOL = stringPreferencesKey("active_tool_v1")
        val ACTIVE_COLOR_ARGB = longPreferencesKey("active_color_argb_v1")
        val ACTIVE_PALETTE_INDEX = intPreferencesKey("active_palette_index_v1")
        val ERASER_SOFTNESS = stringPreferencesKey("eraser_softness_v1")
        val ACTIVE_ROLLER_PATTERN_ID = stringPreferencesKey("active_roller_pattern_id_v1")
        val HINT_REWIND_SEEN = booleanPreferencesKey("hint_rewind_seen")
        val HINT_PINCH_EXIT_SEEN = booleanPreferencesKey("hint_pinch_exit_seen")
        val HINT_TRAY_SWIPE_SEEN = booleanPreferencesKey("hint_tray_swipe_seen")
    }

    private fun decodeCustomPalettePages(raw: String): List<List<Long>> {
        val pages = raw.split(";").map { pageRaw ->
            if (pageRaw.isBlank()) {
                emptyList()
            } else {
                pageRaw.split(",")
                    .mapNotNull { it.trim().toLongOrNull(16) }
                    .take(CUSTOM_PALETTE_SLOTS_PER_PAGE)
            }
        }
        return pages.ifEmpty { listOf(emptyList()) }
    }

    private fun encodeCustomPalettePages(pages: List<List<Long>>): String {
        val normalized = pages.ifEmpty { listOf(emptyList()) }
        return normalized.joinToString(";") { page ->
            page.take(CUSTOM_PALETTE_SLOTS_PER_PAGE).joinToString(",") { it.toString(16) }
        }
    }

    private fun resolveCustomPalettePages(prefs: Preferences): List<List<Long>> {
        val multiPageRaw = prefs[Keys.CUSTOM_PALETTE_PAGES]
        if (multiPageRaw != null) {
            return decodeCustomPalettePages(multiPageRaw)
        }
        val legacyRaw = prefs[Keys.FAVORITE_COLORS]
        if (legacyRaw != null) {
            val legacyColors = legacyRaw
                .split(",")
                .mapNotNull { it.trim().toLongOrNull(16) }
            return if (legacyColors.isEmpty()) listOf(emptyList()) else legacyColors.chunked(CUSTOM_PALETTE_SLOTS_PER_PAGE)
        }
        return defaultCustomPalettePages(DEFAULT_FAVORITE_COLORS)
    }

    private fun writeCustomPalettePages(prefs: androidx.datastore.preferences.core.MutablePreferences, pages: List<List<Long>>) {
        val normalized = pages.ifEmpty { listOf(emptyList()) }
        prefs[Keys.CUSTOM_PALETTE_PAGES] = encodeCustomPalettePages(normalized)
        prefs[Keys.FAVORITE_COLORS] = normalized.flatten().joinToString(",") { it.toString(16) }
    }

    val settingsFlow: Flow<StudioSettings> = combine(
        dataStore.data,
        credentialStore.passwordVersion
    ) { prefs, _ ->
        val legacyPass = prefs[Keys.LEGACY_WEBDAV_PASS]
        if (legacyPass != null) {
            migrateLegacyWebDavPassword(legacyPass)
        }

        val customPages = resolveCustomPalettePages(prefs)
        val favs = customPages.flatten()

        val preset = prefs[Keys.STYLUS_PRESET]?.let { name ->
            StylusPreset.entries.firstOrNull { it.name == name }
        } ?: StylusPreset.STANDARD

        StudioSettings(
            palmRejectionEnabled = prefs[Keys.PALM_REJECTION] ?: false,
            rewindGestureEnabled = prefs[Keys.REWIND_GESTURE] ?: true,
            smartShapeEnabled = prefs[Keys.SMART_SHAPE] ?: true,
            defaultPaperGrain = prefs[Keys.PAPER_GRAIN] ?: true,
            stylusBarrelEraser = prefs[Keys.BARREL_ERASER] ?: true,
            stylusPreset = preset,
            favoriteColors = favs,
            customPalettePages = customPages,
            webDavUrl = prefs[Keys.WEBDAV_URL] ?: "",
            webDavUser = prefs[Keys.WEBDAV_USER] ?: "",
            webDavPass = credentialStore.readPassword(),
            lastWebDavSyncAt = prefs[Keys.LAST_WEBDAV_SYNC_AT] ?: 0L,
            lastOpenedJournalId = prefs[Keys.LAST_JOURNAL_ID] ?: "",
            lastOpenedPageId = prefs[Keys.LAST_PAGE_ID] ?: "",
            journalLastPageIndices = decodeJournalLastPages(prefs[Keys.JOURNAL_LAST_PAGES])
        )
    }

    private suspend fun migrateLegacyWebDavPassword(legacyPass: String) {
        if (legacyPass.isNotEmpty() && !credentialStore.hasEncryptedPassword()) {
            if (!credentialStore.savePassword(legacyPass)) {
                return
            }
        }
        dataStore.edit { prefs ->
            prefs.remove(Keys.LEGACY_WEBDAV_PASS)
        }
    }

    suspend fun migrateLegacyWebDavPasswordIfNeeded() {
        val prefs = dataStore.data.first()
        val legacyPass = prefs[Keys.LEGACY_WEBDAV_PASS]
        if (legacyPass != null) {
            migrateLegacyWebDavPassword(legacyPass)
        }
    }

    internal suspend fun hasLegacyPlaintextWebDavPassword(): Boolean {
        return dataStore.data.first().contains(Keys.LEGACY_WEBDAV_PASS)
    }

    internal suspend fun writeLegacyPlaintextPasswordForTest(password: String) {
        dataStore.edit { prefs ->
            prefs[Keys.LEGACY_WEBDAV_PASS] = password
        }
    }

    suspend fun setPalmRejection(enabled: Boolean) {
        dataStore.edit { it[Keys.PALM_REJECTION] = enabled }
    }

    suspend fun setRewindGesture(enabled: Boolean) {
        dataStore.edit { it[Keys.REWIND_GESTURE] = enabled }
    }

    suspend fun setSmartShape(enabled: Boolean) {
        dataStore.edit { it[Keys.SMART_SHAPE] = enabled }
    }

    suspend fun setDefaultPaperGrain(enabled: Boolean) {
        dataStore.edit { it[Keys.PAPER_GRAIN] = enabled }
    }

    suspend fun setStylusBarrelEraser(enabled: Boolean) {
        dataStore.edit { it[Keys.BARREL_ERASER] = enabled }
    }

    suspend fun setStylusPreset(preset: StylusPreset) {
        dataStore.edit { it[Keys.STYLUS_PRESET] = preset.name }
    }

    suspend fun addFavoriteColor(argb: Long) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            if (pages.any { argb in it }) {
                writeCustomPalettePages(prefs, pages)
                return@edit
            }
            val targetPageIdx = pages.indexOfFirst { it.size < CUSTOM_PALETTE_SLOTS_PER_PAGE }
            if (targetPageIdx >= 0) {
                pages[targetPageIdx].add(argb)
            } else {
                pages.add(mutableListOf(argb))
            }
            writeCustomPalettePages(prefs, pages)
        }
    }

    suspend fun addColorToCustomPalettePage(pageIndex: Int, argb: Long) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            val safePageIdx = pageIndex.coerceIn(0, pages.lastIndex)
            val targetPage = pages[safePageIdx]
            if (argb in targetPage) {
                writeCustomPalettePages(prefs, pages)
                return@edit
            }
            if (targetPage.size < CUSTOM_PALETTE_SLOTS_PER_PAGE) {
                targetPage.add(argb)
            } else {
                pages.add(mutableListOf(argb))
            }
            writeCustomPalettePages(prefs, pages)
        }
    }

    suspend fun replaceCustomPaletteColor(pageIndex: Int, slotIndex: Int, argb: Long) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            if (pageIndex !in pages.indices) return@edit
            val targetPage = pages[pageIndex]
            if (slotIndex !in targetPage.indices) return@edit
            targetPage[slotIndex] = argb
            writeCustomPalettePages(prefs, pages)
        }
    }

    suspend fun removeCustomPaletteColor(pageIndex: Int, slotIndex: Int) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            if (pageIndex !in pages.indices) return@edit
            val targetPage = pages[pageIndex]
            if (slotIndex !in targetPage.indices) return@edit
            targetPage.removeAt(slotIndex)
            writeCustomPalettePages(prefs, pages)
        }
    }

    suspend fun createCustomPalettePage(): Int {
        var newIndex = 0
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            pages.add(mutableListOf())
            newIndex = pages.lastIndex
            writeCustomPalettePages(prefs, pages)
        }
        return newIndex
    }

    suspend fun deleteCustomPalettePage(pageIndex: Int): Int {
        var remainingCount = 1
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { it.toMutableList() }.toMutableList()
            if (pageIndex in pages.indices) {
                if (pages.size > 1) {
                    pages.removeAt(pageIndex)
                } else {
                    pages[0].clear()
                }
            }
            remainingCount = pages.size.coerceAtLeast(1)
            writeCustomPalettePages(prefs, pages)
        }
        return remainingCount
    }

    suspend fun removeFavoriteColor(argb: Long) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPalettePages(prefs).map { page ->
                page.filterNot { it == argb }
            }
            writeCustomPalettePages(prefs, pages)
        }
    }

    internal suspend fun writeLegacyFavoriteColorsForTest(raw: String) {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_PALETTE_PAGES)
            prefs[Keys.FAVORITE_COLORS] = raw
        }
    }

    internal suspend fun clearFavoriteColorsForTest() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_PALETTE_PAGES)
            prefs.remove(Keys.FAVORITE_COLORS)
        }
    }

    suspend fun saveWebDavConfig(url: String, user: String, pass: String): Result<Unit> {
        if (!credentialStore.savePassword(pass)) {
            return Result.failure(IllegalStateException(KEYSTORE_PASSWORD_SAVE_ERROR))
        }
        dataStore.edit { prefs ->
            prefs[Keys.WEBDAV_URL] = url.trim()
            prefs[Keys.WEBDAV_USER] = user.trim()
            prefs.remove(Keys.LEGACY_WEBDAV_PASS)
        }
        return Result.success(Unit)
    }

    companion object {
        const val KEYSTORE_PASSWORD_SAVE_ERROR = "设备安全密钥库异常，未能保存密码，请重试"
    }

    suspend fun saveWebDavSyncMetadata(targetUrl: String, syncToken: String?, syncedAt: Long) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_WEBDAV_SYNC_AT] = syncedAt
            prefs[Keys.LAST_WEBDAV_SYNC_URL] = targetUrl
            if (!syncToken.isNullOrBlank()) {
                prefs[Keys.LAST_WEBDAV_SYNC_TOKEN] = syncToken
            } else {
                prefs.remove(Keys.LAST_WEBDAV_SYNC_TOKEN)
            }
        }
    }

    suspend fun getLastWebDavSyncToken(targetUrl: String): String {
        val prefs = dataStore.data.first()
        val savedUrl = prefs[Keys.LAST_WEBDAV_SYNC_URL].orEmpty()
        if (savedUrl.isNotBlank() && savedUrl != targetUrl) return ""
        return prefs[Keys.LAST_WEBDAV_SYNC_TOKEN].orEmpty()
    }

    suspend fun getLastWebDavSyncAt(): Long {
        return dataStore.data.first()[Keys.LAST_WEBDAV_SYNC_AT] ?: 0L
    }

    internal suspend fun clearWebDavConfigForTest() {
        credentialStore.clearPassword()
        dataStore.edit { prefs ->
            prefs.remove(Keys.WEBDAV_URL)
            prefs.remove(Keys.WEBDAV_USER)
            prefs.remove(Keys.LEGACY_WEBDAV_PASS)
            prefs.remove(Keys.LAST_WEBDAV_SYNC_AT)
            prefs.remove(Keys.LAST_WEBDAV_SYNC_TOKEN)
            prefs.remove(Keys.LAST_WEBDAV_SYNC_URL)
        }
    }

    private fun decodeJournalLastPages(raw: String?): Map<String, Int> {
        if (raw.isNullOrBlank()) return emptyMap()
        val result = LinkedHashMap<String, Int>()
        raw.split(";").forEach { entry ->
            val sep = entry.indexOf('=')
            if (sep > 0 && sep < entry.lastIndex) {
                val journalId = entry.substring(0, sep).trim()
                val pageIndex = entry.substring(sep + 1).trim().toIntOrNull()
                if (journalId.isNotEmpty() && pageIndex != null && pageIndex >= 0) {
                    result[journalId] = pageIndex
                }
            }
        }
        return result
    }

    private fun encodeJournalLastPages(map: Map<String, Int>): String {
        return map.entries
            .filter { it.key.isNotBlank() && it.value >= 0 }
            .joinToString(";") { (journalId, pageIndex) -> "${journalId.replace(";", "").replace("=", "")}=$pageIndex" }
    }

    suspend fun saveLastLocation(journalId: String, pageId: String) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_JOURNAL_ID] = journalId
            prefs[Keys.LAST_PAGE_ID] = pageId
        }
    }

    suspend fun getLastLocation(): Pair<String, String> {
        val prefs = dataStore.data.first()
        return (prefs[Keys.LAST_JOURNAL_ID] ?: "") to (prefs[Keys.LAST_PAGE_ID] ?: "")
    }

    suspend fun clearLastLocation() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.LAST_JOURNAL_ID)
            prefs.remove(Keys.LAST_PAGE_ID)
        }
    }

    suspend fun getJournalLastPageIndices(): Map<String, Int> {
        val prefs = dataStore.data.first()
        return decodeJournalLastPages(prefs[Keys.JOURNAL_LAST_PAGES])
    }

    suspend fun saveJournalLastPageIndex(journalId: String, pageIndex: Int) {
        if (journalId.isBlank()) return
        val safeIdx = pageIndex.coerceAtLeast(0)
        dataStore.edit { prefs ->
            val current = decodeJournalLastPages(prefs[Keys.JOURNAL_LAST_PAGES]).toMutableMap()
            if (current[journalId] == safeIdx) return@edit
            current[journalId] = safeIdx
            prefs[Keys.JOURNAL_LAST_PAGES] = encodeJournalLastPages(current)
        }
    }

    internal suspend fun clearLastLocationForTest() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.LAST_JOURNAL_ID)
            prefs.remove(Keys.LAST_PAGE_ID)
            prefs.remove(Keys.JOURNAL_LAST_PAGES)
        }
    }

    suspend fun isInitialSeedCompleted(): Boolean {
        return dataStore.data.first()[Keys.INITIAL_SEED_COMPLETED] ?: false
    }

    suspend fun markInitialSeedCompleted() {
        dataStore.edit { prefs ->
            prefs[Keys.INITIAL_SEED_COMPLETED] = true
        }
    }

    suspend fun isShowcaseJournalSeeded(): Boolean {
        return dataStore.data.first()[Keys.SHOWCASE_SEEDED] ?: false
    }

    suspend fun markShowcaseJournalSeeded() {
        dataStore.edit { prefs ->
            prefs[Keys.SHOWCASE_SEEDED] = true
        }
    }

    suspend fun getPersistedToolState(): PersistedToolState {
        val prefs = dataStore.data.first()
        val tool = prefs[Keys.ACTIVE_TOOL]?.let { raw ->
            BrushTool.entries.firstOrNull { it.name == raw }
        } ?: BrushTool.FOUNTAIN_PEN
        val colorArgb = sanitizePersistedColorArgb(prefs[Keys.ACTIVE_COLOR_ARGB])
        val customPageCount = maxOf(1, resolveCustomPalettePages(prefs).size)
        val maxPaletteIndex = PaletteCatalog.curatedGroups.size + customPageCount - 1
        val paletteIndex = (prefs[Keys.ACTIVE_PALETTE_INDEX] ?: 0).coerceIn(0, maxPaletteIndex)
        val eraserSoftness = prefs[Keys.ERASER_SOFTNESS]?.let { raw ->
            EraserSoftness.entries.firstOrNull { it.name == raw }
        } ?: EraserSoftness.SOFT
        return PersistedToolState(
            activeTool = tool,
            activeColorArgb = colorArgb,
            activePaletteIndex = paletteIndex,
            eraserSoftness = eraserSoftness
        )
    }

    suspend fun setActiveTool(tool: BrushTool) {
        dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_TOOL] = tool.name
        }
    }

    suspend fun setActiveColorArgb(argb: Long) {
        val safeArgb = sanitizePersistedColorArgb(argb)
        dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_COLOR_ARGB] = safeArgb
        }
    }

    suspend fun setActivePaletteIndex(index: Int) {
        dataStore.edit { prefs ->
            val customPageCount = maxOf(1, resolveCustomPalettePages(prefs).size)
            val maxPaletteIndex = PaletteCatalog.curatedGroups.size + customPageCount - 1
            prefs[Keys.ACTIVE_PALETTE_INDEX] = index.coerceIn(0, maxPaletteIndex)
        }
    }

    suspend fun setEraserSoftness(softness: EraserSoftness) {
        dataStore.edit { prefs ->
            prefs[Keys.ERASER_SOFTNESS] = softness.name
        }
    }

    val activeRollerPatternId: Flow<String> = dataStore.data
        .map { prefs -> RollerPattern.fromIdOrDefault(prefs[Keys.ACTIVE_ROLLER_PATTERN_ID]).id }
        .distinctUntilChanged()

    suspend fun getActiveRollerPatternId(): String {
        return RollerPattern.fromIdOrDefault(
            dataStore.data.first()[Keys.ACTIVE_ROLLER_PATTERN_ID]
        ).id
    }

    suspend fun setActiveRollerPatternId(patternId: String) {
        val normalized = RollerPattern.fromIdOrDefault(patternId).id
        dataStore.edit { prefs ->
            prefs[Keys.ACTIVE_ROLLER_PATTERN_ID] = normalized
        }
    }

    internal suspend fun writeRawToolStateForTest(
        toolName: String? = null,
        colorArgb: Long? = null,
        paletteIndex: Int? = null,
        eraserSoftnessName: String? = null
    ) {
        dataStore.edit { prefs ->
            if (toolName != null) prefs[Keys.ACTIVE_TOOL] = toolName else prefs.remove(Keys.ACTIVE_TOOL)
            if (colorArgb != null) prefs[Keys.ACTIVE_COLOR_ARGB] = colorArgb else prefs.remove(Keys.ACTIVE_COLOR_ARGB)
            if (paletteIndex != null) prefs[Keys.ACTIVE_PALETTE_INDEX] = paletteIndex else prefs.remove(Keys.ACTIVE_PALETTE_INDEX)
            if (eraserSoftnessName != null) prefs[Keys.ERASER_SOFTNESS] = eraserSoftnessName else prefs.remove(Keys.ERASER_SOFTNESS)
        }
    }

    internal suspend fun clearToolStateForTest() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.ACTIVE_TOOL)
            prefs.remove(Keys.ACTIVE_COLOR_ARGB)
            prefs.remove(Keys.ACTIVE_PALETTE_INDEX)
            prefs.remove(Keys.ERASER_SOFTNESS)
            prefs.remove(Keys.ACTIVE_ROLLER_PATTERN_ID)
        }
    }

    private fun resolveGestureHintsSeen(prefs: Preferences): GestureHintsSeen = GestureHintsSeen(
        rewindSeen = prefs[Keys.HINT_REWIND_SEEN] ?: false,
        pinchExitSeen = prefs[Keys.HINT_PINCH_EXIT_SEEN] ?: false,
        traySwipeSeen = prefs[Keys.HINT_TRAY_SWIPE_SEEN] ?: false
    )

    val gestureHintsSeenFlow: Flow<GestureHintsSeen> = dataStore.data
        .map { prefs -> resolveGestureHintsSeen(prefs) }
        .distinctUntilChanged()

    suspend fun getGestureHintsSeen(): GestureHintsSeen {
        return resolveGestureHintsSeen(dataStore.data.first())
    }

    suspend fun isGestureHintSeen(hint: GestureHintType): Boolean {
        return getGestureHintsSeen().isSeen(hint)
    }

    suspend fun markGestureHintSeen(hint: GestureHintType) {
        dataStore.edit { prefs ->
            when (hint) {
                GestureHintType.REWIND -> prefs[Keys.HINT_REWIND_SEEN] = true
                GestureHintType.PINCH_EXIT -> prefs[Keys.HINT_PINCH_EXIT_SEEN] = true
                GestureHintType.TRAY_SWIPE -> prefs[Keys.HINT_TRAY_SWIPE_SEEN] = true
            }
        }
    }

    internal suspend fun clearGestureHintsSeenForTest() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.HINT_REWIND_SEEN)
            prefs.remove(Keys.HINT_PINCH_EXIT_SEEN)
            prefs.remove(Keys.HINT_TRAY_SWIPE_SEEN)
        }
    }
}
