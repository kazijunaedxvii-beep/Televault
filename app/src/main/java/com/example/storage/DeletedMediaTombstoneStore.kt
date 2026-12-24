package com.example.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Durable local tombstone registry preventing deleted photos, videos, or cloud files
 * from resurrecting across MediaStore rescans, background Telegram channel sync, or app restarts.
 */
@Singleton
class DeletedMediaTombstoneStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = context.getSharedPreferences("televault_deleted_tombstones_v1", Context.MODE_PRIVATE)
    private val lock = Any()

    private val deletedCloudIds = ConcurrentHashMap.newKeySet<String>()
    private val deletedMessageKeys = ConcurrentHashMap.newKeySet<String>()
    // deviceKey -> timestamp when deleted; guards against transient MediaStore/ContentObserver lag
    private val deletedDeviceKeys = ConcurrentHashMap<String, Long>()

    init {
        prefs.getStringSet(KEY_CLOUD_IDS, emptySet())?.let { deletedCloudIds.addAll(it) }
        prefs.getStringSet(KEY_MESSAGE_KEYS, emptySet())?.let { deletedMessageKeys.addAll(it) }
        prefs.getStringSet(KEY_DEVICE_KEYS, emptySet())?.forEach { entry ->
            val sep = entry.lastIndexOf('|')
            if (sep > 0) {
                val key = entry.substring(0, sep)
                val ts = entry.substring(sep + 1).toLongOrNull() ?: 0L
                if (key.isNotBlank()) deletedDeviceKeys[key] = ts
            } else if (entry.isNotBlank()) {
                deletedDeviceKeys[entry] = 0L
            }
        }
    }

    fun markCloudDeleted(
        internalIds: Collection<String> = emptyList(),
        channelMessagePairs: Collection<Pair<Long, Long>> = emptyList()
    ) {
        if (internalIds.isEmpty() && channelMessagePairs.isEmpty()) return
        synchronized(lock) {
            internalIds.forEach { id ->
                if (id.isNotBlank()) deletedCloudIds.add(id)
            }
            channelMessagePairs.forEach { (ch, msgId) ->
                if (ch != 0L && msgId > 0L) deletedMessageKeys.add("$ch:$msgId")
            }
            persistLocked()
        }
    }

    fun unmarkCloudDeleted(
        internalIds: Collection<String> = emptyList(),
        channelMessagePairs: Collection<Pair<Long, Long>> = emptyList()
    ) {
        if (internalIds.isEmpty() && channelMessagePairs.isEmpty()) return
        synchronized(lock) {
            internalIds.forEach { deletedCloudIds.remove(it) }
            channelMessagePairs.forEach { (ch, msgId) ->
                deletedMessageKeys.remove("$ch:$msgId")
            }
            persistLocked()
        }
    }

    fun isCloudDeleted(internalId: String?, channelId: Long = 0L, messageId: Long = 0L): Boolean {
        if (!internalId.isNullOrBlank() && internalId in deletedCloudIds) return true
        if (channelId != 0L && messageId > 0L && "$channelId:$messageId" in deletedMessageKeys) return true
        return false
    }

    fun markDeviceDeleted(uniqueKeys: Collection<String>) {
        if (uniqueKeys.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            uniqueKeys.forEach { key ->
                if (key.isNotBlank()) deletedDeviceKeys[key] = now
            }
            persistLocked()
        }
    }

    fun unmarkDeviceDeleted(uniqueKeys: Collection<String>) {
        if (uniqueKeys.isEmpty()) return
        synchronized(lock) {
            var changed = false
            uniqueKeys.forEach { key ->
                if (deletedDeviceKeys.remove(key) != null) changed = true
            }
            if (changed) persistLocked()
        }
    }

    fun isDeviceDeleted(uniqueKey: String?): Boolean {
        if (uniqueKey.isNullOrBlank()) return false
        return deletedDeviceKeys.containsKey(uniqueKey)
    }

    /**
     * Reconciles confirmed device deletions once MediaStore no longer returns those keys,
     * while keeping recently-deleted items suppressed so MediaStore lag cannot resurrect them.
     */
    fun pruneAbsentDeviceKeys(presentInMediaStoreKeys: Set<String>, maxRetentionMs: Long = 120_000L) {
        if (deletedDeviceKeys.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            var changed = false
            val iter = deletedDeviceKeys.entries.iterator()
            while (iter.hasNext()) {
                val (key, deletedAt) = iter.next()
                val goneFromMediaStore = key !in presentInMediaStoreKeys
                val expired = deletedAt > 0L && (now - deletedAt) > maxRetentionMs
                if (goneFromMediaStore && expired) {
                    iter.remove()
                    changed = true
                }
            }
            if (changed) persistLocked()
        }
    }

    fun snapshotDeletedCloudIds(): Set<String> = deletedCloudIds.toSet()

    fun snapshotDeletedDeviceKeys(): Set<String> = deletedDeviceKeys.keys.toSet()

    fun clearAll() {
        synchronized(lock) {
            deletedCloudIds.clear()
            deletedMessageKeys.clear()
            deletedDeviceKeys.clear()
            prefs.edit().clear().apply()
        }
    }

    private fun persistLocked() {
        val deviceEntries = deletedDeviceKeys.entries.mapTo(HashSet(deletedDeviceKeys.size)) { (k, v) ->
            "$k|$v"
        }
        prefs.edit()
            .putStringSet(KEY_CLOUD_IDS, deletedCloudIds.toSet())
            .putStringSet(KEY_MESSAGE_KEYS, deletedMessageKeys.toSet())
            .putStringSet(KEY_DEVICE_KEYS, deviceEntries)
            .apply()
    }

    companion object {
        private const val KEY_CLOUD_IDS = "deleted_cloud_ids"
        private const val KEY_MESSAGE_KEYS = "deleted_message_keys"
        private const val KEY_DEVICE_KEYS = "deleted_device_keys"
    }
}
