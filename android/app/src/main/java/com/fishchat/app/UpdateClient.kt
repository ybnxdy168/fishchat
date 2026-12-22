package com.fishchat.app

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class UpdateInfo(
    val versionCode: Int,
    val versionName: String,
    val size: Long,
    val sha256: String,
    val fileName: String,
)

data class UpdateCheckResult(
    val info: UpdateInfo? = null,
    val message: String = "",
)

/**
 * Talks to a computer's FishChat HTTP(S) endpoint to check for and download a
 * newer APK. It reuses the contact's token and self-signed TLS choice.
 */
object UpdateClient {
    private val defaultClient: OkHttpClient by lazy { buildClient(false) }
    private val trustAllClient: OkHttpClient by lazy { buildClient(true) }

    private fun buildClient(trustAll: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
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

    private fun authHeader(contact: Contact): String = "Bearer ${contact.token}"

    fun fetchInfo(contact: Contact): UpdateCheckResult {
        val base = baseUrl(contact) ?: return UpdateCheckResult(message = "联系人地址格式不对")
        val url = base.newBuilder()
            .addPathSegment("fishchat")
            .addPathSegment("update")
            .addPathSegment("info")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(contact))
            .header("Accept", "application/json")
            .build()
        return try {
            clientFor(contact).newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val parsedMessage = try {
                        JSONObject(body).optString("message", "")
                    } catch (_: Exception) {
                        ""
                    }
                    val message = when (response.code) {
                        401, 403 -> "电脑端拒绝了更新请求（token 不对？）"
                        else -> parsedMessage.ifBlank { "电脑端返回 HTTP ${response.code}" }
                    }
                    return UpdateCheckResult(message = message)
                }
                val json = try {
                    JSONObject(body)
                } catch (_: Exception) {
                    return UpdateCheckResult(message = "电脑端返回的更新信息格式不对")
                }
                if (!json.optBoolean("ok", false) || !json.optBoolean("available", false)) {
                    return UpdateCheckResult(message = json.optString("message", "电脑端没有配置更新包"))
                }
                val versionCode = json.optInt("versionCode", -1)
                val sha256 = json.optString("sha256", "")
                if (versionCode <= 0 || sha256.isBlank()) {
                    return UpdateCheckResult(message = "电脑端的更新包信息不完整")
                }
                UpdateCheckResult(
                    info = UpdateInfo(
                        versionCode = versionCode,
                        versionName = json.optString("versionName", ""),
                        size = json.optLong("size", 0L),
                        sha256 = sha256,
                        fileName = json.optString("fileName", "fishchat-update.apk"),
                    ),
                )
            }
        } catch (error: Exception) {
            UpdateCheckResult(message = "检查更新失败：${error.message ?: "网络错误"}")
        }
    }

    fun download(
        contact: Contact,
        info: UpdateInfo,
        destination: File,
        onProgress: (Int) -> Unit,
    ): String? {
        val base = baseUrl(contact) ?: return "联系人地址格式不对"
        val url = base.newBuilder()
            .addPathSegment("fishchat")
            .addPathSegment("update")
            .addPathSegment("app.apk")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", authHeader(contact))
            .build()
        return try {
            destination.parentFile?.mkdirs()
            clientFor(contact).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return "下载失败：HTTP ${response.code}"
                }
                val body = response.body ?: return "下载失败：没有响应内容"
                val total = body.contentLength().takeIf { it > 0 } ?: info.size
                body.byteStream().use { input ->
                    FileOutputStream(destination).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        var lastPercent = -1
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            if (total > 0) {
                                val percent = ((copied * 100) / total).toInt().coerceIn(0, 100)
                                if (percent != lastPercent) {
                                    lastPercent = percent
                                    onProgress(percent)
                                }
                            }
                        }
                    }
                }
            }
            if (destination.length() != info.size) {
                destination.delete()
                return "下载的安装包大小不对"
            }
            val digest = MessageDigest.getInstance("SHA-256")
            destination.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            if (!actual.equals(info.sha256, ignoreCase = true)) {
                destination.delete()
                return "下载的安装包校验失败"
            }
            onProgress(100)
            null
        } catch (error: Exception) {
            destination.delete()
            "下载失败：${error.message ?: "网络错误"}"
        }
    }
}
