package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cloudDataStore by preferencesDataStore(name = "cloud")

/** How the last upload attempt ended. [value] is the number of events sent (OK) or the clock error in ms (CLOCK_SKEW). */
data class LastSync(val atMs: Long, val kind: Kind, val value: Long) {
    enum class Kind { OK, CLOCK_SKEW, OFFLINE }
}

/** What the sync remembers between launches: who this phone is, what it already sent, and how the last try went. */
class CloudStore(context: Context) {
    private val ds = context.applicationContext.cloudDataStore

    private object Keys {
        val deviceId = stringPreferencesKey("device_id")
        val uploaded = stringSetPreferencesKey("uploaded")
        val lastAt = longPreferencesKey("last_sync_at")
        val lastKind = stringPreferencesKey("last_sync_kind")
        val lastValue = longPreferencesKey("last_sync_value")
    }

    /**
     * Random, made once. It only keeps event ids unique across phones. It is the handle for asking
     * that the events of this phone be erased (cloud/tools/delete_device.py), so the app shows it
     * in the settings.
     */
    suspend fun deviceId(): String {
        ds.data.first()[Keys.deviceId]?.let { return it }
        var id = ""
        ds.edit { p -> id = p[Keys.deviceId] ?: UUID.randomUUID().toString().also { p[Keys.deviceId] = it } }
        return id
    }

    suspend fun uploaded(): Set<String> = ds.data.first()[Keys.uploaded].orEmpty()

    /** Same as [uploaded], but follows the changes: the settings list updates itself after an upload. */
    val uploadedFlow: Flow<Set<String>> = ds.data.map { it[Keys.uploaded].orEmpty() }

    /** Adds [done] and forgets keys of rows that no longer exist ([alive]), so the set cannot grow forever. */
    suspend fun markUploaded(done: Set<String>, alive: Set<String>) {
        ds.edit { p -> p[Keys.uploaded] = (p[Keys.uploaded].orEmpty() + done).intersect(alive + done) }
    }

    /** Null until the first attempt. */
    val lastSync: Flow<LastSync?> = ds.data.map { p ->
        val at = p[Keys.lastAt] ?: return@map null
        val kind = p[Keys.lastKind]?.let { runCatching { LastSync.Kind.valueOf(it) }.getOrNull() } ?: return@map null
        LastSync(at, kind, p[Keys.lastValue] ?: 0L)
    }

    suspend fun setLastSync(last: LastSync) {
        ds.edit { p ->
            p[Keys.lastAt] = last.atMs
            p[Keys.lastKind] = last.kind.name
            p[Keys.lastValue] = last.value
        }
    }
}
