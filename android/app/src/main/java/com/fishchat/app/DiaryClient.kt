package com.fishchat.app

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class DiaryEntry(
    val id: String,
    val date: String,
    val heading: String,
    val content: String,
    val author: String,
)

data class DiarySnapshot(
    val today: String = "",
    val writtenToday: Boolean = false,
    val entries: List<DiaryEntry> = emptyList(),
    val message: String = "",
)

/**
 * Talks to a computer's FishChat HTTP(S) endpoint for the shared diary. The
 * diary lives in the computer's workspace folder, so both fish see the same
 * entries; the phone just reads it through whichever contact answers.
 */
object DiaryClient {
    private val defaultClient: OkHttpClient by lazy { buildClient(false) }
    private val trustAllClient: OkHttpClient by lazy { buildClient(true) }

    private fun buildClient(trustAll: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
        if (trustAll) {
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            builder.sslSocketFactory(context.socketFactory, trustManager)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    private fun clientFor(contact: Contact): OkHttpClient =
        if (contact.allowSelfSigned) trustAllClient else defaultClient

    private fun baseUrl(contact: Contact): HttpUrl? {
        var text = contact.address.trim()
        if (text.isEmpty()) return null
        if (!text.contains("://")) text = "ws://$text"
        text = when {
            text.startsWith("ws://", ignoreCase = true) -> "http://" + text.substring(5)
            text.startsWith("wss://", ignoreCase = true) -> "https://" + text.substring(6)
            text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true) -> text
            else -> return null
        }
        val parsed = text.toHttpUrlOrNull() ?: return null
        return parsed.newBuilder().encodedPath("/").query(null).fragment(null).build()
    }

    fun fetch(contact: Contact): DiarySnapshot {
        val base = baseUrl(contact) ?: return DiarySnapshot(message = "联系人地址格式不对")
        val url = base.newBuilder().addPathSegment("fishchat").addPathSegment("diary").build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${contact.token}")
            .header("Accept", "application/json")
            .build()
        return try {
            clientFor(contact).newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return DiarySnapshot(message = if (response.code == 401 || response.code == 403) "电脑端拒绝了请求（token 不对？）" else "电脑端返回 HTTP ${response.code}")
                }
                val json = try { JSONObject(body) } catch (_: Exception) { return DiarySnapshot(message = "日记格式不对") }
                if (!json.optBoolean("ok", false)) {
                    return DiarySnapshot(message = json.optString("message", "电脑端读不到日记"))
                }
                val list = json.optJSONArray("entries") ?: org.json.JSONArray()
                val entries = ArrayList<DiaryEntry>()
                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    entries.add(
                        DiaryEntry(
                            id = item.optString("id"),
                            date = item.optString("date"),
                            heading = item.optString("heading"),
                            content = item.optString("content"),
                            author = item.optString("author", json.optString("author", contact.name)),
                        ),
                    )
                }
                DiarySnapshot(
                    today = json.optString("today"),
                    writtenToday = json.optBoolean("writtenToday", false),
                    entries = entries,
                )
            }
        } catch (error: Exception) {
            DiarySnapshot(message = "连接电脑失败：${error.message ?: "网络错误"}")
        }
    }

    fun requestNew(contact: Contact): String? {
        val base = baseUrl(contact) ?: return "联系人地址格式不对"
        val url = base.newBuilder()
            .addPathSegment("fishchat")
            .addPathSegment("diary")
            .addPathSegment("request")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${contact.token}")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            clientFor(contact).newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = try { JSONObject(body) } catch (_: Exception) { return if (response.isSuccessful) null else "电脑端返回 HTTP ${response.code}" }
                if (!response.isSuccessful || !json.optBoolean("ok", false)) {
                    return json.optString("message", "电脑端没能开始写日记（HTTP ${response.code}）")
                }
                null
            }
        } catch (error: Exception) {
            "连接电脑失败：${error.message ?: "网络错误"}"
        }
    }
}
