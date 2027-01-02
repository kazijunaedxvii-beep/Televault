package com.example.core.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.ThemePreference
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "televault_settings")

@Immutable
data class AppSettings(
    val selectedChannelId: Long? = null,
    val selectedChannelTitle: String? = null,
    val channelVerified: Boolean = false,
    val autoBackupEnabled: Boolean = false,
    val autoVideoBackupEnabled: Boolean = true,
    val backupPaused: Boolean = false,
    val wifiOnlyBackup: Boolean = true,
    val backupFolderUris: Set<String> = emptySet(),
    val selectedMediaBucketIds: Set<String> = emptySet(),
    val enabledPresetBackupFolders: Set<String> = emptySet(),
    val presetBackupMigrated: Boolean = false,
    val lastBackupTimestamp: Long = 0L,
    val backupExcludePatterns: String = "",
    val themePreference: ThemePreference = ThemePreference.PURE_BLACK,
    val dynamicColor: Boolean = false,
    val lastSyncTimestamp: Long = 0L,
    val lastSyncedMessageId: Long = 0L,
    val lastSyncedChannelId: Long? = null,
    val maxCacheSizeMb: Int = 512,
    val photoGridColumns: Int = 3,
    val vaultBiometricEnabled: Boolean = true,
    val vaultEncryptUploads: Boolean = true,
    val vaultAutoLockSeconds: Int = 60,
    val vaultBlockScreenshots: Boolean = true,
    val vaultManifestMessageId: Long = 0L,
    val vaultManifestRevision: Int = 0,
    val driveGridView: Boolean = false,
    val maxConcurrentTransfers: Int = 3,
    val duplicateScanWifiOnly: Boolean = true,
    val duplicateScanPaused: Boolean = false,
    val duplicateScanLastCompletedAt: Long = 0L,
    val pendingCloudIndexPublish: Boolean = false
)

@Singleton
class AppSettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val SELECTED_CHANNEL_ID = longPreferencesKey("selected_channel_id")
        val SELECTED_CHANNEL_TITLE = stringPreferencesKey("selected_channel_title")
        val CHANNEL_VERIFIED = booleanPreferencesKey("channel_verified")
        val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
        val AUTO_VIDEO_BACKUP_ENABLED = booleanPreferencesKey("auto_video_backup_enabled")
        val BACKUP_PAUSED = booleanPreferencesKey("backup_paused")
        val WIFI_ONLY_BACKUP = booleanPreferencesKey("wifi_only_backup")
        val BACKUP_FOLDER_URIS = stringSetPreferencesKey("backup_folder_uris")
        val SELECTED_MEDIA_BUCKET_IDS = stringSetPreferencesKey("selected_media_bucket_ids")
        val ENABLED_PRESET_BACKUP_FOLDERS = stringSetPreferencesKey("enabled_preset_backup_folders")
        val PRESET_BACKUP_MIGRATED = booleanPreferencesKey("preset_backup_migrated")
        val LAST_BACKUP_TIMESTAMP = longPreferencesKey("last_backup_timestamp")
        val BACKUP_EXCLUDE_PATTERNS = stringPreferencesKey("backup_exclude_patterns")
        val THEME_PREFERENCE = stringPreferencesKey("theme_preference")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val LAST_SYNC_TIMESTAMP = longPreferencesKey("last_sync_timestamp")
        val LAST_SYNCED_MESSAGE_ID = longPreferencesKey("last_synced_message_id")
        val LAST_SYNCED_CHANNEL_ID = longPreferencesKey("last_synced_channel_id")
        val MAX_CACHE_SIZE_MB = intPreferencesKey("max_cache_size_mb")
        val PHOTO_GRID_COLUMNS = intPreferencesKey("photo_grid_columns")
        val VAULT_BIOMETRIC_ENABLED = booleanPreferencesKey("vault_biometric_enabled")
        val VAULT_ENCRYPT_UPLOADS = booleanPreferencesKey("vault_encrypt_uploads")
        val VAULT_AUTO_LOCK_SECONDS = intPreferencesKey("vault_auto_lock_seconds")
        val VAULT_BLOCK_SCREENSHOTS = booleanPreferencesKey("vault_block_screenshots")
        val VAULT_MANIFEST_MESSAGE_ID = longPreferencesKey("vault_manifest_message_id")
        val VAULT_MANIFEST_REVISION = intPreferencesKey("vault_manifest_revision")
        val DRIVE_GRID_VIEW = booleanPreferencesKey("drive_grid_view")
        val MAX_CONCURRENT_TRANSFERS = intPreferencesKey("max_concurrent_transfers")
        val DUPLICATE_SCAN_WIFI_ONLY = booleanPreferencesKey("duplicate_scan_wifi_only")
        val DUPLICATE_SCAN_PAUSED = booleanPreferencesKey("duplicate_scan_paused")
        val DUPLICATE_SCAN_LAST_COMPLETED_AT = longPreferencesKey("duplicate_scan_last_completed_at")
        val PENDING_CLOUD_INDEX_PUBLISH = booleanPreferencesKey("pending_cloud_index_publish")
    }

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            selectedChannelId = prefs[Keys.SELECTED_CHANNEL_ID],
            selectedChannelTitle = prefs[Keys.SELECTED_CHANNEL_TITLE],
            channelVerified = prefs[Keys.CHANNEL_VERIFIED] ?: false,
            autoBackupEnabled = prefs[Keys.AUTO_BACKUP_ENABLED] ?: false,
            autoVideoBackupEnabled = prefs[Keys.AUTO_VIDEO_BACKUP_ENABLED] ?: true,
            backupPaused = prefs[Keys.BACKUP_PAUSED] ?: false,
            wifiOnlyBackup = prefs[Keys.WIFI_ONLY_BACKUP] ?: true,
            backupFolderUris = prefs[Keys.BACKUP_FOLDER_URIS] ?: emptySet(),
            selectedMediaBucketIds = prefs[Keys.SELECTED_MEDIA_BUCKET_IDS] ?: emptySet(),
            enabledPresetBackupFolders = prefs[Keys.ENABLED_PRESET_BACKUP_FOLDERS] ?: emptySet(),
            presetBackupMigrated = prefs[Keys.PRESET_BACKUP_MIGRATED] ?: false,
            lastBackupTimestamp = prefs[Keys.LAST_BACKUP_TIMESTAMP] ?: 0L,
            backupExcludePatterns = prefs[Keys.BACKUP_EXCLUDE_PATTERNS] ?: "",
            themePreference = ThemePreference.fromStoredValue(prefs[Keys.THEME_PREFERENCE]),
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: false,
            lastSyncTimestamp = prefs[Keys.LAST_SYNC_TIMESTAMP] ?: 0L,
            lastSyncedMessageId = prefs[Keys.LAST_SYNCED_MESSAGE_ID] ?: 0L,
            lastSyncedChannelId = prefs[Keys.LAST_SYNCED_CHANNEL_ID],
            maxCacheSizeMb = prefs[Keys.MAX_CACHE_SIZE_MB] ?: 512,
            photoGridColumns = prefs[Keys.PHOTO_GRID_COLUMNS] ?: 3,
            vaultBiometricEnabled = prefs[Keys.VAULT_BIOMETRIC_ENABLED] ?: true,
            vaultEncryptUploads = prefs[Keys.VAULT_ENCRYPT_UPLOADS] ?: true,
            vaultAutoLockSeconds = prefs[Keys.VAULT_AUTO_LOCK_SECONDS] ?: 60,
            vaultBlockScreenshots = prefs[Keys.VAULT_BLOCK_SCREENSHOTS] ?: true,
            vaultManifestMessageId = prefs[Keys.VAULT_MANIFEST_MESSAGE_ID] ?: 0L,
            vaultManifestRevision = prefs[Keys.VAULT_MANIFEST_REVISION] ?: 0,
            driveGridView = prefs[Keys.DRIVE_GRID_VIEW] ?: false,
            maxConcurrentTransfers = (prefs[Keys.MAX_CONCURRENT_TRANSFERS] ?: 3).coerceIn(1, 5),
            duplicateScanWifiOnly = prefs[Keys.DUPLICATE_SCAN_WIFI_ONLY] ?: true,
            duplicateScanPaused = prefs[Keys.DUPLICATE_SCAN_PAUSED] ?: false,
            duplicateScanLastCompletedAt = prefs[Keys.DUPLICATE_SCAN_LAST_COMPLETED_AT] ?: 0L,
            pendingCloudIndexPublish = prefs[Keys.PENDING_CLOUD_INDEX_PUBLISH] ?: false
        )
    }

    suspend fun getSnapshot(): AppSettings = settingsFlow.first()

    suspend fun setSelectedChannel(channelId: Long, title: String, verified: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SELECTED_CHANNEL_ID] = channelId
            prefs[Keys.SELECTED_CHANNEL_TITLE] = title
            prefs[Keys.CHANNEL_VERIFIED] = verified
        }
    }

    suspend fun clearSelectedChannel() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.SELECTED_CHANNEL_ID)
            prefs.remove(Keys.SELECTED_CHANNEL_TITLE)
            prefs[Keys.CHANNEL_VERIFIED] = false
        }
    }

    suspend fun setAutoBackupEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.AUTO_BACKUP_ENABLED] = enabled
            if (enabled) it[Keys.BACKUP_PAUSED] = false
        }
    }

    suspend fun setAutoVideoBackupEnabled(enabled: Boolean) {
        context.dataStore.edit {
            it[Keys.AUTO_VIDEO_BACKUP_ENABLED] = enabled
            if (enabled) it[Keys.BACKUP_PAUSED] = false
        }
    }

    suspend fun setBackupPaused(paused: Boolean) {
        context.dataStore.edit { it[Keys.BACKUP_PAUSED] = paused }
    }

    suspend fun setWifiOnlyBackup(wifiOnly: Boolean) {
        context.dataStore.edit { it[Keys.WIFI_ONLY_BACKUP] = wifiOnly }
    }

    suspend fun addBackupFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.BACKUP_FOLDER_URIS] ?: emptySet()
            prefs[Keys.BACKUP_FOLDER_URIS] = current + uriString
        }
    }

    suspend fun removeBackupFolderUri(uriString: String) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.BACKUP_FOLDER_URIS] ?: emptySet()
            prefs[Keys.BACKUP_FOLDER_URIS] = current - uriString
        }
    }

    suspend fun setSelectedMediaBucketIds(bucketIds: Set<String>) {
        context.dataStore.edit { prefs ->
            prefs[Keys.SELECTED_MEDIA_BUCKET_IDS] = bucketIds
        }
    }

    suspend fun setMediaBucketSelected(bucketId: String, selected: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.SELECTED_MEDIA_BUCKET_IDS] ?: emptySet()
            prefs[Keys.SELECTED_MEDIA_BUCKET_IDS] = if (selected) current + bucketId else current - bucketId
        }
    }

    suspend fun setPresetBackupFolderEnabled(presetKey: String, enabled: Boolean) {
        context.dataStore.edit { prefs ->
            val current = prefs[Keys.ENABLED_PRESET_BACKUP_FOLDERS] ?: emptySet()
            prefs[Keys.ENABLED_PRESET_BACKUP_FOLDERS] = if (enabled) current + presetKey else current - presetKey
            prefs[Keys.PRESET_BACKUP_MIGRATED] = true
        }
    }

    suspend fun setEnabledPresetBackupFolders(keys: Set<String>, markMigrated: Boolean = true) {
        context.dataStore.edit { prefs ->
            prefs[Keys.ENABLED_PRESET_BACKUP_FOLDERS] = keys
            if (markMigrated) {
                prefs[Keys.PRESET_BACKUP_MIGRATED] = true
            }
        }
    }

    suspend fun markPresetBackupMigrated() {
        context.dataStore.edit { prefs ->
            prefs[Keys.PRESET_BACKUP_MIGRATED] = true
        }
    }

    suspend fun setLastBackupTimestamp(timestamp: Long) {
        context.dataStore.edit { it[Keys.LAST_BACKUP_TIMESTAMP] = timestamp }
    }

    suspend fun setBackupExcludePatterns(patterns: String) {
        context.dataStore.edit { it[Keys.BACKUP_EXCLUDE_PATTERNS] = patterns }
    }

    suspend fun setThemePreference(preference: ThemePreference) {
        writePersistedThemeSync(context, preference)
        context.dataStore.edit { it[Keys.THEME_PREFERENCE] = preference.name }
    }

    suspend fun migrateLegacyThemeIfNeeded() {
        context.dataStore.edit { prefs ->
            val raw = prefs[Keys.THEME_PREFERENCE]
            val resolved = when {
                ThemePreference.isLegacyDarkValue(raw) -> {
                    prefs[Keys.THEME_PREFERENCE] = ThemePreference.MIDNIGHT_DIM.name
                    ThemePreference.MIDNIGHT_DIM
                }
                ThemePreference.isLegacyLightOrSystemValue(raw) -> {
                    prefs[Keys.THEME_PREFERENCE] = ThemePreference.PURE_BLACK.name
                    ThemePreference.PURE_BLACK
                }
                else -> ThemePreference.fromStoredValue(raw)
            }
            writePersistedThemeSync(context, resolved)
        }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setLastSyncTimestamp(timestamp: Long) {
        context.dataStore.edit { it[Keys.LAST_SYNC_TIMESTAMP] = timestamp }
    }

    suspend fun setLastSyncCursor(
        channelId: Long,
        latestMessageId: Long,
        timestamp: Long,
        forceLatest: Boolean = false
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_TIMESTAMP] = timestamp
            if (latestMessageId >= 0L) {
                val prevChannel = prefs[Keys.LAST_SYNCED_CHANNEL_ID]
                val prevMsg = prefs[Keys.LAST_SYNCED_MESSAGE_ID] ?: 0L
                val nextMsg = if (!forceLatest && prevChannel == channelId) maxOf(prevMsg, latestMessageId) else latestMessageId
                prefs[Keys.LAST_SYNCED_CHANNEL_ID] = channelId
                prefs[Keys.LAST_SYNCED_MESSAGE_ID] = nextMsg
            }
        }
    }

    suspend fun setMaxCacheSizeMb(sizeMb: Int) {
        context.dataStore.edit { it[Keys.MAX_CACHE_SIZE_MB] = sizeMb.coerceIn(128, 4096) }
    }

    suspend fun setPhotoGridColumns(columns: Int) {
        context.dataStore.edit { it[Keys.PHOTO_GRID_COLUMNS] = columns.coerceIn(2, 5) }
    }

    suspend fun setVaultBiometricEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VAULT_BIOMETRIC_ENABLED] = enabled }
    }

    suspend fun setVaultEncryptUploads(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VAULT_ENCRYPT_UPLOADS] = enabled }
    }

    suspend fun setVaultAutoLockSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.VAULT_AUTO_LOCK_SECONDS] = seconds.coerceIn(0, 600) }
    }

    suspend fun setVaultBlockScreenshots(enabled: Boolean) {
        context.dataStore.edit { it[Keys.VAULT_BLOCK_SCREENSHOTS] = enabled }
    }

    suspend fun setVaultManifestMeta(messageId: Long, revision: Int) {
        context.dataStore.edit {
            it[Keys.VAULT_MANIFEST_MESSAGE_ID] = messageId
            it[Keys.VAULT_MANIFEST_REVISION] = revision
        }
    }

    suspend fun setDriveGridView(grid: Boolean) {
        context.dataStore.edit { it[Keys.DRIVE_GRID_VIEW] = grid }
    }

    suspend fun setMaxConcurrentTransfers(count: Int) {
        context.dataStore.edit { it[Keys.MAX_CONCURRENT_TRANSFERS] = count.coerceIn(1, 5) }
    }

    suspend fun setDuplicateScanWifiOnly(wifiOnly: Boolean) {
        context.dataStore.edit { it[Keys.DUPLICATE_SCAN_WIFI_ONLY] = wifiOnly }
    }

    suspend fun setDuplicateScanPaused(paused: Boolean) {
        context.dataStore.edit { it[Keys.DUPLICATE_SCAN_PAUSED] = paused }
    }

    suspend fun setDuplicateScanLastCompletedAt(timestamp: Long) {
        context.dataStore.edit { it[Keys.DUPLICATE_SCAN_LAST_COMPLETED_AT] = timestamp }
    }

    suspend fun setPendingCloudIndexPublish(pending: Boolean) {
        context.dataStore.edit { it[Keys.PENDING_CLOUD_INDEX_PUBLISH] = pending }
    }

    suspend fun clearAll() {
        context.dataStore.edit { it.clear() }
    }

    companion object {
        private const val SYNC_THEME_PREFS = "televault_theme_sync"
        private const val SYNC_THEME_KEY = "theme_preference"
        private const val SYNC_CHANNEL_SCAN_PREFS = "televault_channel_scan_sync"
        private const val SYNC_COMPLETED_CHANNELS_KEY = "completed_channel_ids"

        fun writePersistedThemeSync(context: Context, preference: ThemePreference) {
            runCatching {
                context.getSharedPreferences(SYNC_THEME_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(SYNC_THEME_KEY, preference.name)
                    .apply()
            }
        }

        fun readPersistedThemeSync(context: Context): ThemePreference {
            return runCatching {
                val raw = context.getSharedPreferences(SYNC_THEME_PREFS, Context.MODE_PRIVATE)
                    .getString(SYNC_THEME_KEY, null)
                ThemePreference.fromStoredValue(raw)
            }.getOrDefault(ThemePreference.PURE_BLACK)
        }

        fun markChannelScanCompletedSync(context: Context, channelId: Long) {
            runCatching {
                val prefs = context.getSharedPreferences(SYNC_CHANNEL_SCAN_PREFS, Context.MODE_PRIVATE)
                val existing = prefs.getStringSet(SYNC_COMPLETED_CHANNELS_KEY, emptySet()).orEmpty()
                val updated = existing.toMutableSet().apply { add(channelId.toString()) }
                prefs.edit().putStringSet(SYNC_COMPLETED_CHANNELS_KEY, updated).apply()
            }
        }

        fun isChannelScanCompletedSync(context: Context, channelId: Long): Boolean {
            return runCatching {
                context.getSharedPreferences(SYNC_CHANNEL_SCAN_PREFS, Context.MODE_PRIVATE)
                    .getStringSet(SYNC_COMPLETED_CHANNELS_KEY, emptySet())
                    ?.contains(channelId.toString()) == true
            }.getOrDefault(false)
        }

        fun clearCompletedChannelScansSync(context: Context) {
            runCatching {
                context.getSharedPreferences(SYNC_CHANNEL_SCAN_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .remove(SYNC_COMPLETED_CHANNELS_KEY)
                    .apply()
            }
        }
    }
}

