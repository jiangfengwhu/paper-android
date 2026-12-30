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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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
private const val EMPTY_SLOT_TOKEN = "_"

sealed class CustomPaletteWriteResult {
    data class SavedToSlot(
        val pageIndex: Int,
        val slotIndex: Int,
        val argb: Long
    ) : CustomPaletteWriteResult()

    data class ReplacedSlot(
        val pageIndex: Int,
        val slotIndex: Int,
        val argb: Long,
        val previousArgb: Long
    ) : CustomPaletteWriteResult()

    data class DuplicateInPage(
        val pageIndex: Int,
        val existingSlotIndex: Int,
        val argb: Long
    ) : CustomPaletteWriteResult()

    data class InvalidSlot(
        val pageIndex: Int,
        val slotIndex: Int,
        val reason: String
    ) : CustomPaletteWriteResult()
}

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

internal fun emptyCustomPaletteSlotPage(): List<Long?> = List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }

internal fun normalizeCustomPaletteSlotPage(slots: List<Long?>): List<Long?> {
    return List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { idx -> slots.getOrNull(idx) }
}

internal fun defaultCustomPaletteSlotPages(pages: List<List<Long>>): List<List<Long?>> {
    val safePages = pages.ifEmpty { listOf(emptyList()) }
    return safePages.map { page ->
        List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { idx -> page.getOrNull(idx) }
    }
}

internal fun applyCustomPaletteSlotAssignment(
    pages: List<List<Long?>>,
    pageIndex: Int,
    slotIndex: Int,
    argb: Long
): Pair<List<List<Long?>>, CustomPaletteWriteResult> {
    val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        .map { normalizeCustomPaletteSlotPage(it).toMutableList() }
        .toMutableList()
    if (pageIndex !in normalized.indices) {
        return normalized.map { it.toList() } to CustomPaletteWriteResult.InvalidSlot(
            pageIndex = pageIndex,
            slotIndex = slotIndex,
            reason = "页码越界"
        )
    }
    if (slotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) {
        return normalized.map { it.toList() } to CustomPaletteWriteResult.InvalidSlot(
            pageIndex = pageIndex,
            slotIndex = slotIndex,
            reason = "槽位越界"
        )
    }
    val targetPage = normalized[pageIndex]
    val existingSlotIndex = targetPage.indexOfFirst { it == argb }
    if (existingSlotIndex >= 0) {
        return normalized.map { it.toList() } to CustomPaletteWriteResult.DuplicateInPage(
            pageIndex = pageIndex,
            existingSlotIndex = existingSlotIndex,
            argb = argb
        )
    }
    val previous = targetPage[slotIndex]
    targetPage[slotIndex] = argb
    val result = if (previous == null) {
        CustomPaletteWriteResult.SavedToSlot(
            pageIndex = pageIndex,
            slotIndex = slotIndex,
            argb = argb
        )
    } else {
        CustomPaletteWriteResult.ReplacedSlot(
            pageIndex = pageIndex,
            slotIndex = slotIndex,
            argb = argb,
            previousArgb = previous
        )
    }
    return normalized.map { it.toList() } to result
}

internal fun applyCustomPaletteFavoriteAdd(
    pages: List<List<Long?>>,
    pageIndex: Int?,
    argb: Long
): Pair<List<List<Long?>>, CustomPaletteWriteResult> {
    val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        .map { normalizeCustomPaletteSlotPage(it).toMutableList() }
        .toMutableList()
    if (pageIndex != null) {
        val safePageIdx = pageIndex.coerceIn(0, normalized.lastIndex)
        val targetPage = normalized[safePageIdx]
        val existingSlot = targetPage.indexOfFirst { it == argb }
        if (existingSlot >= 0) {
            return normalized.map { it.toList() } to CustomPaletteWriteResult.DuplicateInPage(
                pageIndex = safePageIdx,
                existingSlotIndex = existingSlot,
                argb = argb
            )
        }
        val emptySlot = targetPage.indexOfFirst { it == null }
        if (emptySlot >= 0) {
            targetPage[emptySlot] = argb
            return normalized.map { it.toList() } to CustomPaletteWriteResult.SavedToSlot(
                pageIndex = safePageIdx,
                slotIndex = emptySlot,
                argb = argb
            )
        }
        val newPage = MutableList<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }
        newPage[0] = argb
        normalized.add(newPage)
        return normalized.map { it.toList() } to CustomPaletteWriteResult.SavedToSlot(
            pageIndex = normalized.lastIndex,
            slotIndex = 0,
            argb = argb
        )
    } else {
        normalized.forEachIndexed { idx, page ->
            val existingSlot = page.indexOfFirst { it == argb }
            if (existingSlot >= 0) {
                return normalized.map { it.toList() } to CustomPaletteWriteResult.DuplicateInPage(
                    pageIndex = idx,
                    existingSlotIndex = existingSlot,
                    argb = argb
                )
            }
        }
        val targetPageIdx = normalized.indexOfFirst { page -> page.any { it == null } }
        if (targetPageIdx >= 0) {
            val emptySlot = normalized[targetPageIdx].indexOfFirst { it == null }
            normalized[targetPageIdx][emptySlot] = argb
            return normalized.map { it.toList() } to CustomPaletteWriteResult.SavedToSlot(
                pageIndex = targetPageIdx,
                slotIndex = emptySlot,
                argb = argb
            )
        }
        val newPage = MutableList<Long?>(CUSTOM_PALETTE_SLOTS_PER_PAGE) { null }
        newPage[0] = argb
        normalized.add(newPage)
        return normalized.map { it.toList() } to CustomPaletteWriteResult.SavedToSlot(
            pageIndex = normalized.lastIndex,
            slotIndex = 0,
            argb = argb
        )
    }
}

internal fun applyCustomPaletteSlotSwap(
    pages: List<List<Long?>>,
    pageIndex: Int,
    fromSlotIndex: Int,
    toSlotIndex: Int
): Pair<List<List<Long?>>, Boolean> {
    val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        .map { normalizeCustomPaletteSlotPage(it).toMutableList() }
        .toMutableList()
    if (pageIndex !in normalized.indices) return normalized.map { it.toList() } to false
    if (fromSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) return normalized.map { it.toList() } to false
    if (toSlotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) return normalized.map { it.toList() } to false
    if (fromSlotIndex == toSlotIndex) return normalized.map { it.toList() } to false
    val targetPage = normalized[pageIndex]
    val fromColor = targetPage[fromSlotIndex] ?: return normalized.map { it.toList() } to false
    val toColor = targetPage[toSlotIndex]
    targetPage[toSlotIndex] = fromColor
    targetPage[fromSlotIndex] = toColor
    return normalized.map { it.toList() } to true
}

internal fun applyCustomPaletteSlotRemove(
    pages: List<List<Long?>>,
    pageIndex: Int,
    slotIndex: Int
): Pair<List<List<Long?>>, Boolean> {
    val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        .map { normalizeCustomPaletteSlotPage(it).toMutableList() }
        .toMutableList()
    if (pageIndex !in normalized.indices) return normalized.map { it.toList() } to false
    if (slotIndex !in 0 until CUSTOM_PALETTE_SLOTS_PER_PAGE) return normalized.map { it.toList() } to false
    val targetPage = normalized[pageIndex]
    if (targetPage[slotIndex] == null) return normalized.map { it.toList() } to false
    targetPage[slotIndex] = null
    return normalized.map { it.toList() } to true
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
    val customPaletteSlotPages: List<List<Long?>> = defaultCustomPaletteSlotPages(customPalettePages),
    val webDavUrl: String = "",
    val webDavUser: String = "",
    val webDavPass: String = "",
    val webDavCredentialDecryptionFailed: Boolean = false,
    val lastWebDavSyncAt: Long = 0L,
    val lastOpenedJournalId: String = "",
    val lastOpenedPageId: String = "",
    val journalLastPageIndices: Map<String, Int> = emptyMap()
)

class PreferencesRepository(
    private val context: Context,
    internal val credentialStore: WebDavCredentialStore = WebDavCredentialStore(context)
) {

    internal var dataStoreOverrideForTest: DataStore<Preferences>? = null

    private val dataStore: DataStore<Preferences>
        get() = dataStoreOverrideForTest ?: getStudioDataStore(context)

    internal object Keys {
        val PALM_REJECTION = booleanPreferencesKey("palm_rejection")
        val REWIND_GESTURE = booleanPreferencesKey("rewind_gesture")
        val SMART_SHAPE = booleanPreferencesKey("smart_shape")
        val PAPER_GRAIN = booleanPreferencesKey("paper_grain")
        val BARREL_ERASER = booleanPreferencesKey("barrel_eraser")
        val STYLUS_PRESET = stringPreferencesKey("stylus_preset")
        val FAVORITE_COLORS = stringPreferencesKey("favorite_colors")
        val CUSTOM_PALETTE_PAGES = stringPreferencesKey("custom_palette_pages_v1")
        val CUSTOM_PALETTE_SLOT_PAGES = stringPreferencesKey("custom_palette_pages_v2")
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

    private fun decodeCustomPaletteSlotPagesV2(raw: String): List<List<Long?>> {
        val pages = raw.split(";").map { pageRaw ->
            if (pageRaw.isBlank()) {
                emptyCustomPaletteSlotPage()
            } else {
                val tokens = pageRaw.split(",")
                List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { idx ->
                    val token = tokens.getOrNull(idx)?.trim().orEmpty()
                    if (token.isEmpty() || token == EMPTY_SLOT_TOKEN) {
                        null
                    } else {
                        token.toLongOrNull(16)
                    }
                }
            }
        }
        return pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
    }

    private fun decodeLegacyCustomPalettePagesV1(raw: String): List<List<Long?>> {
        val pages = raw.split(";").map { pageRaw ->
            if (pageRaw.isBlank()) {
                emptyCustomPaletteSlotPage()
            } else {
                val colors = pageRaw.split(",")
                    .mapNotNull { it.trim().toLongOrNull(16) }
                    .take(CUSTOM_PALETTE_SLOTS_PER_PAGE)
                List(CUSTOM_PALETTE_SLOTS_PER_PAGE) { idx -> colors.getOrNull(idx) }
            }
        }
        return pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
    }

    private fun encodeCustomPaletteSlotPagesV2(pages: List<List<Long?>>): String {
        val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        return normalized.joinToString(";") { page ->
            normalizeCustomPaletteSlotPage(page).joinToString(",") { slot ->
                slot?.toString(16) ?: EMPTY_SLOT_TOKEN
            }
        }
    }

    private fun encodeCustomPalettePagesV1(pages: List<List<Long?>>): String {
        val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
        return normalized.joinToString(";") { page ->
            page.filterNotNull()
                .take(CUSTOM_PALETTE_SLOTS_PER_PAGE)
                .joinToString(",") { it.toString(16) }
        }
    }

    private data class RawSettingsSnapshot(
        val palmRejection: Boolean?,
        val rewindGesture: Boolean?,
        val smartShape: Boolean?,
        val paperGrain: Boolean?,
        val barrelEraser: Boolean?,
        val stylusPreset: String?,
        val customPaletteSlotPagesRaw: String?,
        val customPalettePagesRaw: String?,
        val favoriteColorsRaw: String?,
        val webDavUrl: String?,
        val webDavUser: String?,
        val legacyWebDavPass: String?,
        val lastWebDavSyncAt: Long?,
        val lastJournalId: String?,
        val lastPageId: String?,
        val journalLastPagesRaw: String?
    )

    private data class ParsedSettings(
        val palmRejectionEnabled: Boolean,
        val rewindGestureEnabled: Boolean,
        val smartShapeEnabled: Boolean,
        val defaultPaperGrain: Boolean,
        val stylusBarrelEraser: Boolean,
        val stylusPreset: StylusPreset,
        val favoriteColors: List<Long>,
        val customPalettePages: List<List<Long>>,
        val customPaletteSlotPages: List<List<Long?>>,
        val webDavUrl: String,
        val webDavUser: String,
        val lastWebDavSyncAt: Long,
        val lastOpenedJournalId: String,
        val lastOpenedPageId: String,
        val journalLastPageIndices: Map<String, Int>,
        val minPasswordVersion: Long
    )

    private fun extractRawSettingsSnapshot(prefs: Preferences): RawSettingsSnapshot {
        return RawSettingsSnapshot(
            palmRejection = prefs[Keys.PALM_REJECTION],
            rewindGesture = prefs[Keys.REWIND_GESTURE],
            smartShape = prefs[Keys.SMART_SHAPE],
            paperGrain = prefs[Keys.PAPER_GRAIN],
            barrelEraser = prefs[Keys.BARREL_ERASER],
            stylusPreset = prefs[Keys.STYLUS_PRESET],
            customPaletteSlotPagesRaw = prefs[Keys.CUSTOM_PALETTE_SLOT_PAGES],
            customPalettePagesRaw = prefs[Keys.CUSTOM_PALETTE_PAGES],
            favoriteColorsRaw = prefs[Keys.FAVORITE_COLORS],
            webDavUrl = prefs[Keys.WEBDAV_URL],
            webDavUser = prefs[Keys.WEBDAV_USER],
            legacyWebDavPass = prefs[Keys.LEGACY_WEBDAV_PASS],
            lastWebDavSyncAt = prefs[Keys.LAST_WEBDAV_SYNC_AT],
            lastJournalId = prefs[Keys.LAST_JOURNAL_ID],
            lastPageId = prefs[Keys.LAST_PAGE_ID],
            journalLastPagesRaw = prefs[Keys.JOURNAL_LAST_PAGES]
        )
    }

    private fun resolveCustomPaletteSlotPages(
        slotPagesRaw: String?,
        multiPageRaw: String?,
        legacyRaw: String?
    ): List<List<Long?>> {
        if (slotPagesRaw != null) {
            return decodeCustomPaletteSlotPagesV2(slotPagesRaw)
        }
        if (multiPageRaw != null) {
            return decodeLegacyCustomPalettePagesV1(multiPageRaw)
        }
        if (legacyRaw != null) {
            val legacyColors = legacyRaw
                .split(",")
                .mapNotNull { it.trim().toLongOrNull(16) }
            return if (legacyColors.isEmpty()) {
                listOf(emptyCustomPaletteSlotPage())
            } else {
                defaultCustomPaletteSlotPages(legacyColors.chunked(CUSTOM_PALETTE_SLOTS_PER_PAGE))
            }
        }
        return defaultCustomPaletteSlotPages(defaultCustomPalettePages(DEFAULT_FAVORITE_COLORS))
    }

    private fun resolveCustomPaletteSlotPages(prefs: Preferences): List<List<Long?>> {
        return resolveCustomPaletteSlotPages(
            slotPagesRaw = prefs[Keys.CUSTOM_PALETTE_SLOT_PAGES],
            multiPageRaw = prefs[Keys.CUSTOM_PALETTE_PAGES],
            legacyRaw = prefs[Keys.FAVORITE_COLORS]
        )
    }

    private fun buildParsedSettings(
        snapshot: RawSettingsSnapshot,
        minPasswordVersion: Long
    ): ParsedSettings {
        val customSlotPages = resolveCustomPaletteSlotPages(
            slotPagesRaw = snapshot.customPaletteSlotPagesRaw,
            multiPageRaw = snapshot.customPalettePagesRaw,
            legacyRaw = snapshot.favoriteColorsRaw
        )
        val customPages = customSlotPages.map { it.filterNotNull() }
        val favs = customPages.flatten()

        val preset = snapshot.stylusPreset?.let { name ->
            StylusPreset.entries.firstOrNull { it.name == name }
        } ?: StylusPreset.STANDARD

        return ParsedSettings(
            palmRejectionEnabled = snapshot.palmRejection ?: false,
            rewindGestureEnabled = snapshot.rewindGesture ?: true,
            smartShapeEnabled = snapshot.smartShape ?: true,
            defaultPaperGrain = snapshot.paperGrain ?: true,
            stylusBarrelEraser = snapshot.barrelEraser ?: true,
            stylusPreset = preset,
            favoriteColors = favs,
            customPalettePages = customPages,
            customPaletteSlotPages = customSlotPages,
            webDavUrl = snapshot.webDavUrl ?: "",
            webDavUser = snapshot.webDavUser ?: "",
            lastWebDavSyncAt = snapshot.lastWebDavSyncAt ?: 0L,
            lastOpenedJournalId = snapshot.lastJournalId ?: "",
            lastOpenedPageId = snapshot.lastPageId ?: "",
            journalLastPageIndices = decodeJournalLastPages(snapshot.journalLastPagesRaw),
            minPasswordVersion = minPasswordVersion
        )
    }

    private fun writeCustomPaletteSlotPages(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        pages: List<List<Long?>>
    ) {
        val normalized = pages.ifEmpty { listOf(emptyCustomPaletteSlotPage()) }
            .map { normalizeCustomPaletteSlotPage(it) }
        prefs[Keys.CUSTOM_PALETTE_SLOT_PAGES] = encodeCustomPaletteSlotPagesV2(normalized)
        prefs[Keys.CUSTOM_PALETTE_PAGES] = encodeCustomPalettePagesV1(normalized)
        prefs[Keys.FAVORITE_COLORS] = normalized.flatten().filterNotNull().joinToString(",") { it.toString(16) }
    }

    val customPaletteSlotPagesFlow: Flow<List<List<Long?>>> = dataStore.data
        .map { prefs ->
            Triple(
                prefs[Keys.CUSTOM_PALETTE_SLOT_PAGES],
                prefs[Keys.CUSTOM_PALETTE_PAGES],
                prefs[Keys.FAVORITE_COLORS]
            )
        }
        .distinctUntilChanged()
        .map { (slotPagesRaw, multiPageRaw, legacyRaw) ->
            resolveCustomPaletteSlotPages(slotPagesRaw, multiPageRaw, legacyRaw)
        }
        .distinctUntilChanged()

    private val parsedSettingsFlow: Flow<ParsedSettings> = flow {
        var minPasswordVersion = 0L
        dataStore.data
            .map { prefs -> extractRawSettingsSnapshot(prefs) }
            .distinctUntilChanged()
            .collect { snapshot ->
                val legacyPass = snapshot.legacyWebDavPass
                if (legacyPass != null) {
                    val migrated = migrateLegacyWebDavPassword(legacyPass)
                    if (migrated) {
                        minPasswordVersion = maxOf(minPasswordVersion, credentialStore.passwordVersion.value)
                        return@collect
                    }
                }
                emit(buildParsedSettings(snapshot, minPasswordVersion))
            }
    }

    internal val passwordStateFlow: Flow<Pair<Long, WebDavPasswordReadResult>> =
        credentialStore.passwordVersion
            .map { version -> version to credentialStore.readPasswordStateAsync() }
            .flowOn(Dispatchers.IO)

    val settingsFlow: Flow<StudioSettings> = combine(
        parsedSettingsFlow,
        passwordStateFlow
    ) { parsed, (passwordVersion, passwordState) ->
        if (passwordVersion < parsed.minPasswordVersion) {
            null
        } else {
            val resolvedWebDavPass = when (passwordState) {
                is WebDavPasswordReadResult.Decrypted -> passwordState.password
                WebDavPasswordReadResult.NotSet,
                WebDavPasswordReadResult.DecryptionFailed -> ""
            }
            StudioSettings(
                palmRejectionEnabled = parsed.palmRejectionEnabled,
                rewindGestureEnabled = parsed.rewindGestureEnabled,
                smartShapeEnabled = parsed.smartShapeEnabled,
                defaultPaperGrain = parsed.defaultPaperGrain,
                stylusBarrelEraser = parsed.stylusBarrelEraser,
                stylusPreset = parsed.stylusPreset,
                favoriteColors = parsed.favoriteColors,
                customPalettePages = parsed.customPalettePages,
                customPaletteSlotPages = parsed.customPaletteSlotPages,
                webDavUrl = parsed.webDavUrl,
                webDavUser = parsed.webDavUser,
                webDavPass = resolvedWebDavPass,
                webDavCredentialDecryptionFailed = passwordState is WebDavPasswordReadResult.DecryptionFailed,
                lastWebDavSyncAt = parsed.lastWebDavSyncAt,
                lastOpenedJournalId = parsed.lastOpenedJournalId,
                lastOpenedPageId = parsed.lastOpenedPageId,
                journalLastPageIndices = parsed.journalLastPageIndices
            )
        }
    }
        .filterNotNull()
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    private suspend fun migrateLegacyWebDavPassword(legacyPass: String): Boolean {
        if (legacyPass.isNotEmpty() && !credentialStore.hasEncryptedPasswordAsync()) {
            if (!credentialStore.savePasswordAsync(legacyPass)) {
                return false
            }
        }
        dataStore.edit { prefs ->
            prefs.remove(Keys.LEGACY_WEBDAV_PASS)
        }
        return true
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

    suspend fun addFavoriteColor(argb: Long): CustomPaletteWriteResult {
        var result: CustomPaletteWriteResult = CustomPaletteWriteResult.InvalidSlot(0, 0, "未写入")
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs)
            val (updated, writeResult) = applyCustomPaletteFavoriteAdd(
                pages = pages,
                pageIndex = null,
                argb = argb
            )
            result = writeResult
            writeCustomPaletteSlotPages(prefs, updated)
        }
        return result
    }

    suspend fun addColorToCustomPalettePage(pageIndex: Int, argb: Long): CustomPaletteWriteResult {
        var result: CustomPaletteWriteResult = CustomPaletteWriteResult.InvalidSlot(pageIndex, 0, "未写入")
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs)
            val (updated, writeResult) = applyCustomPaletteFavoriteAdd(
                pages = pages,
                pageIndex = pageIndex,
                argb = argb
            )
            result = writeResult
            writeCustomPaletteSlotPages(prefs, updated)
        }
        return result
    }

    suspend fun assignCustomPaletteSlot(
        pageIndex: Int,
        slotIndex: Int,
        argb: Long
    ): CustomPaletteWriteResult {
        var result: CustomPaletteWriteResult = CustomPaletteWriteResult.InvalidSlot(pageIndex, slotIndex, "未写入")
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs)
            val (updated, writeResult) = applyCustomPaletteSlotAssignment(
                pages = pages,
                pageIndex = pageIndex,
                slotIndex = slotIndex,
                argb = argb
            )
            result = writeResult
            if (writeResult is CustomPaletteWriteResult.SavedToSlot ||
                writeResult is CustomPaletteWriteResult.ReplacedSlot
            ) {
                writeCustomPaletteSlotPages(prefs, updated)
            }
        }
        return result
    }

    suspend fun replaceCustomPaletteColor(
        pageIndex: Int,
        slotIndex: Int,
        argb: Long
    ): CustomPaletteWriteResult {
        return assignCustomPaletteSlot(pageIndex, slotIndex, argb)
    }

    suspend fun reorderCustomPaletteColor(
        pageIndex: Int,
        fromSlotIndex: Int,
        toSlotIndex: Int
    ): Boolean {
        var moved = false
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs)
            val (updated, didSwap) = applyCustomPaletteSlotSwap(
                pages = pages,
                pageIndex = pageIndex,
                fromSlotIndex = fromSlotIndex,
                toSlotIndex = toSlotIndex
            )
            moved = didSwap
            if (didSwap) {
                writeCustomPaletteSlotPages(prefs, updated)
            }
        }
        return moved
    }

    suspend fun removeCustomPaletteColor(pageIndex: Int, slotIndex: Int): Boolean {
        var removed = false
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs)
            val (updated, didRemove) = applyCustomPaletteSlotRemove(
                pages = pages,
                pageIndex = pageIndex,
                slotIndex = slotIndex
            )
            removed = didRemove
            if (didRemove) {
                writeCustomPaletteSlotPages(prefs, updated)
            }
        }
        return removed
    }

    suspend fun createCustomPalettePage(): Int {
        var newIndex = 0
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs).toMutableList()
            pages.add(emptyCustomPaletteSlotPage())
            newIndex = pages.lastIndex
            writeCustomPaletteSlotPages(prefs, pages)
        }
        return newIndex
    }

    suspend fun deleteCustomPalettePage(pageIndex: Int): Int {
        var remainingCount = 1
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs).toMutableList()
            if (pageIndex in pages.indices) {
                if (pages.size > 1) {
                    pages.removeAt(pageIndex)
                } else {
                    pages[0] = emptyCustomPaletteSlotPage()
                }
            }
            remainingCount = pages.size.coerceAtLeast(1)
            writeCustomPaletteSlotPages(prefs, pages)
        }
        return remainingCount
    }

    suspend fun removeFavoriteColor(argb: Long) {
        dataStore.edit { prefs ->
            val pages = resolveCustomPaletteSlotPages(prefs).map { page ->
                page.map { slot -> if (slot == argb) null else slot }
            }
            writeCustomPaletteSlotPages(prefs, pages)
        }
    }

    internal suspend fun writeLegacyFavoriteColorsForTest(raw: String) {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_PALETTE_SLOT_PAGES)
            prefs.remove(Keys.CUSTOM_PALETTE_PAGES)
            prefs[Keys.FAVORITE_COLORS] = raw
        }
    }

    internal suspend fun writeLegacyV1CustomPalettePagesForTest(raw: String) {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_PALETTE_SLOT_PAGES)
            prefs[Keys.CUSTOM_PALETTE_PAGES] = raw
        }
    }

    internal suspend fun clearFavoriteColorsForTest() {
        dataStore.edit { prefs ->
            prefs.remove(Keys.CUSTOM_PALETTE_SLOT_PAGES)
            prefs.remove(Keys.CUSTOM_PALETTE_PAGES)
            prefs.remove(Keys.FAVORITE_COLORS)
        }
    }

    suspend fun saveWebDavConfig(url: String, user: String, pass: String): Result<Unit> {
        if (!credentialStore.savePasswordAsync(pass)) {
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
        credentialStore.clearPasswordAsync()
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

    suspend fun applyPageMovePreferenceUpdates(
        sourceRemainingCounts: Map<String, Int>,
        targetJournalId: String,
        targetPageIndex: Int,
        movedPageIds: Set<String>
    ) {
        if (sourceRemainingCounts.isEmpty() && targetJournalId.isBlank() && movedPageIds.isEmpty()) return
        dataStore.edit { prefs ->
            val current = decodeJournalLastPages(prefs[Keys.JOURNAL_LAST_PAGES]).toMutableMap()
            var indicesChanged = false
            sourceRemainingCounts.forEach { (sourceJournalId, remainingCount) ->
                val prevIdx = current[sourceJournalId]
                if (prevIdx != null) {
                    val clamped = prevIdx.coerceIn(0, (remainingCount - 1).coerceAtLeast(0))
                    if (clamped != prevIdx) {
                        current[sourceJournalId] = clamped
                        indicesChanged = true
                    }
                }
            }
            if (targetJournalId.isNotBlank()) {
                val safeTargetIdx = targetPageIndex.coerceAtLeast(0)
                if (current[targetJournalId] != safeTargetIdx) {
                    current[targetJournalId] = safeTargetIdx
                    indicesChanged = true
                }
            }
            if (indicesChanged) {
                prefs[Keys.JOURNAL_LAST_PAGES] = encodeJournalLastPages(current)
            }
            val lastPageId = prefs[Keys.LAST_PAGE_ID].orEmpty()
            if (lastPageId.isNotEmpty() && lastPageId in movedPageIds && targetJournalId.isNotBlank()) {
                prefs[Keys.LAST_JOURNAL_ID] = targetJournalId
                prefs[Keys.LAST_PAGE_ID] = lastPageId
            }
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
        val customPageCount = maxOf(1, resolveCustomPaletteSlotPages(prefs).size)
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
            val customPageCount = maxOf(1, resolveCustomPaletteSlotPages(prefs).size)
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
