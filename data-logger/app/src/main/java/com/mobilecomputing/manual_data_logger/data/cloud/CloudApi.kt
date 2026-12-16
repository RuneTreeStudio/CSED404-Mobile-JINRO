package com.mobilecomputing.manual_data_logger.data.cloud

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The calls to the backend (cloud/README.md). Blocking: use it from a background dispatcher, as CloudSync does. */
class CloudApi(
    baseUrl: String,
    private val apiKey: String,
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build(),
) {
    private val base = baseUrl.trimEnd('/')

    sealed interface Upload {
        /** [rejected] are events the server will never accept (off-contract): do not resend them. */
        data class Done(val accepted: Int, val duplicates: Int, val rejected: Set<String>) : Upload
        data class ClockSkew(val skewMs: Long) : Upload
        data class Failed(val reason: String) : Upload
    }

    /** The answer of GET /cycles, as it is. Throws an [IOException] if it cannot be had. */
    fun getCycles(): String {
        val request = Request.Builder().url("$base/cycles").header("x-api-key", apiKey).build()
        return client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            r.body.string()
        }
    }

    fun postEvents(deviceId: String, events: List<JSONObject>, nowMs: Long): Upload {
        val body = JSONObject()
            .put("deviceId", deviceId)
            .put("sentAt", nowMs)
            .put("events", JSONArray(events))
            .toString()
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url("$base/events").header("x-api-key", apiKey).post(body).build()
        return try {
            client.newCall(request).execute().use { r ->
                val text = r.body.string()
                when {
                    r.code == 422 -> Upload.ClockSkew(JSONObject(text).optLong("skewMs"))
                    !r.isSuccessful -> Upload.Failed("HTTP ${r.code}")
                    else -> {
                        val o = JSONObject(text)
                        val rejected = o.optJSONArray("rejected")?.let { a ->
                            (0 until a.length()).mapNotNull { a.getJSONObject(it).optString("eventId").ifEmpty { null } }
                        }.orEmpty().toSet()
                        Upload.Done(o.optInt("accepted"), o.optInt("duplicates"), rejected)
                    }
                }
            }
        } catch (e: IOException) {
            Upload.Failed(e.message ?: "network")
        } catch (e: JSONException) {
            Upload.Failed("bad response")
        }
    }
}
