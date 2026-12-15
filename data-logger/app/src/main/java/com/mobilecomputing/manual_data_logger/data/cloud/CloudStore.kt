package com.mobilecomputing.manual_data_logger.data.cloud

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.first

private val Context.cloudDataStore by preferencesDataStore(name = "cloud")

/** What the sync remembers between launches: who this phone is, and what it already sent. */
class CloudStore(context: Context) {
    private val ds = context.applicationContext.cloudDataStore

    private object Keys {
        val deviceId = stringPreferencesKey("device_id")
        val uploaded = stringSetPreferencesKey("uploaded")
    }

    /**
     * Random, made once. It only keeps event ids unique across phones. It is the handle for asking
     * that the events of this phone be erased (cloud/tools/delete_device.py), so the app should be
     * able to show it.
     */
    suspend fun deviceId(): String {
        ds.data.first()[Keys.deviceId]?.let { return it }
        var id = ""
        ds.edit { p -> id = p[Keys.deviceId] ?: UUID.randomUUID().toString().also { p[Keys.deviceId] = it } }
        return id
    }

    suspend fun uploaded(): Set<String> = ds.data.first()[Keys.uploaded].orEmpty()

    /** Adds [done] and forgets keys of rows that no longer exist ([alive]), so the set cannot grow forever. */
    suspend fun markUploaded(done: Set<String>, alive: Set<String>) {
        ds.edit { p -> p[Keys.uploaded] = (p[Keys.uploaded].orEmpty() + done).intersect(alive + done) }
    }
}
