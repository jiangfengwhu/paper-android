package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.data.model.StylusPreset
import kotlinx.coroutines.flow.Flow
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

data class StudioSettings(
    val palmRejectionEnabled: Boolean = false,
    val rewindGestureEnabled: Boolean = true,
    val smartShapeEnabled: Boolean = true,
    val defaultPaperGrain: Boolean = true,
    val stylusBarrelEraser: Boolean = true,
    val stylusPreset: StylusPreset = StylusPreset.STANDARD,
    val favoriteColors: List<Long> = listOf(
        0xFFC85D3EL,
        0xFF5E7A67L,
        0xFF3E5C76L,
        0xFFE6A74FL,
        0xFF2C2A29L
    ),
    val webDavUrl: String = "",
    val webDavUser: String = "",
    val webDavPass: String = "",
    val lastOpenedJournalId: String = "",
    val lastOpenedPageId: String = ""
)

class PreferencesRepository(private val context: Context) {

    private val dataStore: DataStore<Preferences>
        get() = getStudioDataStore(context)

    private object Keys {
        val PALM_REJECTION = booleanPreferencesKey("palm_rejection")
        val REWIND_GESTURE = booleanPreferencesKey("rewind_gesture")
        val SMART_SHAPE = booleanPreferencesKey("smart_shape")
        val PAPER_GRAIN = booleanPreferencesKey("paper_grain")
        val BARREL_ERASER = booleanPreferencesKey("barrel_eraser")
        val STYLUS_PRESET = stringPreferencesKey("stylus_preset")
        val FAVORITE_COLORS = stringPreferencesKey("favorite_colors")
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val WEBDAV_PASS = stringPreferencesKey("webdav_pass")
        val LAST_JOURNAL_ID = stringPreferencesKey("last_journal_id")
        val LAST_PAGE_ID = stringPreferencesKey("last_page_id")
        val INITIAL_SEED_COMPLETED = booleanPreferencesKey("initial_seed_completed_v1")
        val SHOWCASE_SEEDED = booleanPreferencesKey("showcase_journal_seeded_v1")
    }

    val settingsFlow: Flow<StudioSettings> = dataStore.data.map { prefs ->
        val favRaw = prefs[Keys.FAVORITE_COLORS]
        val favs = favRaw
            ?.split(",")
            ?.mapNotNull { it.trim().toLongOrNull(16) }
            ?.takeIf { it.isNotEmpty() }
            ?: StudioSettings().favoriteColors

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
            webDavUrl = prefs[Keys.WEBDAV_URL] ?: "",
            webDavUser = prefs[Keys.WEBDAV_USER] ?: "",
            webDavPass = prefs[Keys.WEBDAV_PASS] ?: "",
            lastOpenedJournalId = prefs[Keys.LAST_JOURNAL_ID] ?: "",
            lastOpenedPageId = prefs[Keys.LAST_PAGE_ID] ?: ""
        )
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
            val current = prefs[Keys.FAVORITE_COLORS]
                ?.split(",")
                ?.mapNotNull { it.trim().toLongOrNull(16) }
                ?: StudioSettings().favoriteColors
            val updated = (listOf(argb) + current.filterNot { it == argb }).take(14)
            prefs[Keys.FAVORITE_COLORS] = updated.joinToString(",") { it.toString(16) }
        }
    }

    suspend fun removeFavoriteColor(argb: Long) {
        dataStore.edit { prefs ->
            val current = prefs[Keys.FAVORITE_COLORS]
                ?.split(",")
                ?.mapNotNull { it.trim().toLongOrNull(16) }
                ?: StudioSettings().favoriteColors
            val updated = current.filterNot { it == argb }
            prefs[Keys.FAVORITE_COLORS] = updated.joinToString(",") { it.toString(16) }
        }
    }

    suspend fun saveWebDavConfig(url: String, user: String, pass: String) {
        dataStore.edit { prefs ->
            prefs[Keys.WEBDAV_URL] = url.trim()
            prefs[Keys.WEBDAV_USER] = user.trim()
            prefs[Keys.WEBDAV_PASS] = pass
        }
    }

    suspend fun saveLastLocation(journalId: String, pageId: String) {
        dataStore.edit { prefs ->
            prefs[Keys.LAST_JOURNAL_ID] = journalId
            prefs[Keys.LAST_PAGE_ID] = pageId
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
}
