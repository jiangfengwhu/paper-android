package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.example.data.model.StylusPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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
    val lastWebDavSyncAt: Long = 0L,
    val lastOpenedJournalId: String = "",
    val lastOpenedPageId: String = ""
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
        val WEBDAV_URL = stringPreferencesKey("webdav_url")
        val WEBDAV_USER = stringPreferencesKey("webdav_user")
        val LEGACY_WEBDAV_PASS = stringPreferencesKey("webdav_pass")
        val LAST_WEBDAV_SYNC_AT = longPreferencesKey("last_webdav_sync_at")
        val LAST_WEBDAV_SYNC_TOKEN = stringPreferencesKey("last_webdav_sync_token")
        val LAST_WEBDAV_SYNC_URL = stringPreferencesKey("last_webdav_sync_url")
        val LAST_JOURNAL_ID = stringPreferencesKey("last_journal_id")
        val LAST_PAGE_ID = stringPreferencesKey("last_page_id")
        val INITIAL_SEED_COMPLETED = booleanPreferencesKey("initial_seed_completed_v1")
        val SHOWCASE_SEEDED = booleanPreferencesKey("showcase_journal_seeded_v1")
    }

    val settingsFlow: Flow<StudioSettings> = combine(
        dataStore.data,
        credentialStore.passwordVersion
    ) { prefs, _ ->
        val legacyPass = prefs[Keys.LEGACY_WEBDAV_PASS]
        if (legacyPass != null) {
            migrateLegacyWebDavPassword(legacyPass)
        }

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
            webDavPass = credentialStore.readPassword(),
            lastWebDavSyncAt = prefs[Keys.LAST_WEBDAV_SYNC_AT] ?: 0L,
            lastOpenedJournalId = prefs[Keys.LAST_JOURNAL_ID] ?: "",
            lastOpenedPageId = prefs[Keys.LAST_PAGE_ID] ?: ""
        )
    }

    private suspend fun migrateLegacyWebDavPassword(legacyPass: String) {
        if (legacyPass.isNotEmpty() && !credentialStore.hasEncryptedPassword()) {
            credentialStore.savePassword(legacyPass)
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
        credentialStore.savePassword(pass)
        dataStore.edit { prefs ->
            prefs[Keys.WEBDAV_URL] = url.trim()
            prefs[Keys.WEBDAV_USER] = user.trim()
            prefs.remove(Keys.LEGACY_WEBDAV_PASS)
        }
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
