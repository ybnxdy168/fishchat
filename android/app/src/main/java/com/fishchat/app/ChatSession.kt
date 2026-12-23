package com.fishchat.app

import android.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.math.min

class ChatSession(
    initialContact: Contact,
    private val storage: Storage,
    private val clientId: String,
    private val scope: CoroutineScope,
    private val isChatActive: (String) -> Boolean,
    private val onNewMessage: (Contact, ChatMessage, Int) -> Unit,
) {
    private val _contact = MutableStateFlow(initialContact)
    val contact: StateFlow<Contact> = _contact.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _connection = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connection: StateFlow<ConnectionState> = _connection.asStateFlow()

    private val _serverName = MutableStateFlow(initialContact.name)
    val serverName: StateFlow<String> = _serverName.asStateFlow()

    private val _generating = MutableStateFlow(false)
    val generating: StateFlow<Boolean> = _generating.asStateFlow()

    private val _onlineClients = MutableStateFlow(0)
    val onlineClients: StateFlow<Int> = _onlineClients.asStateFlow()

    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val defaultHttpClient: OkHttpClient = buildHttpClient(trustAll = false)
    private val selfSignedHttpClient: OkHttpClient = buildHttpClient(trustAll = true)

    private fun buildHttpClient(trustAll: Boolean): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
        if (trustAll) {
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
            builder.sslSocketFactory(sslContext.socketFactory, trustManager)
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    private var socket: WebSocket? = null
    private var connecting = false
    private var manualClose = false
    private var authFailed = false
    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null
    private var syncInProgress = false
    private var resendAfterSync = false

    init {
        _messages.value = pruneImageData(sortMessages(storage.loadMessages(initialContact.id)))
        _unread.value = storage.loadUnread(initialContact.id)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@ChatSession) {
                if (webSocket !== socket) return
                connecting = false
                _connection.value = ConnectionState.AUTHENTICATING
                sendAuthLocked(webSocket)
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            synchronized(this@ChatSession) {
                if (webSocket !== socket) return
                handleIncomingLocked(text)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            try {
                webSocket.close(1000, null)
            } catch (_: Exception) {
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            synchronized(this@ChatSession) {
                if (webSocket !== socket) return
                socket = null
                connecting = false
                markPendingFailedLocked()
                if (manualClose) {
                    _connection.value = ConnectionState.DISCONNECTED
                } else if (code == 4001 || authFailed) {
                    authFailed = true
                    _connection.value = ConnectionState.AUTH_FAILED
                } else {
                    scheduleReconnectLocked()
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            synchronized(this@ChatSession) {
                if (webSocket !== socket) return
                socket = null
                connecting = false
                markPendingFailedLocked()
                if (manualClose) {
                    _connection.value = ConnectionState.DISCONNECTED
                } else if (authFailed) {
                    _connection.value = ConnectionState.AUTH_FAILED
                } else {
                    // Network failures reconnect silently; only protocol/auth errors
                    // surface as a snackbar.
                    scheduleReconnectLocked()
                }
            }
        }
    }

    @Synchronized
    fun connect() {
        if (manualClose || authFailed) return
        val state = _connection.value
        if (state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.AUTHENTICATING
        ) return
        if (connecting) return
        val url = normalizeWsUrl(_contact.value.address)
        if (url == null) {
            authFailed = true
            _connection.value = ConnectionState.AUTH_FAILED
            _lastError.value = "地址格式不对，请检查联系人地址"
            return
        }
        reconnectJob?.cancel()
        reconnectJob = null
        connecting = true
        _connection.value = if (reconnectAttempt > 0) ConnectionState.RECONNECTING else ConnectionState.CONNECTING
        val request = Request.Builder().url(url).build()
        val httpClient = if (_contact.value.allowSelfSigned) selfSignedHttpClient else defaultHttpClient
        socket = httpClient.newWebSocket(request, listener)
    }

    @Synchronized
    fun reconnectNow() {
        if (manualClose || authFailed) return
        val state = _connection.value
        if (state == ConnectionState.CONNECTED ||
            state == ConnectionState.CONNECTING ||
            state == ConnectionState.AUTHENTICATING
        ) return
        if (connecting) return
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        connect()
    }

    @Synchronized
    fun sendText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        val id = UUID.randomUUID().toString()
        val message = ChatMessage(
            id = id,
            role = "user",
            text = text,
            ts = System.currentTimeMillis(),
            seq = null,
            clientMsgId = id,
            clientId = clientId,
            status = MessageStatus.SENDING,
        )
        sendLocalMessageLocked(message)
    }

    @Synchronized
    fun sendImage(bytes: ByteArray, mimeType: String, fileName: String?, caption: String? = null): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return false
        val message = buildImageMessage(bytes, mimeType, fileName, cleanCaption(caption))
        sendLocalMessageLocked(message)
        return true
    }

    /**
     * Send several pictures picked in one go. Every picture becomes its own
     * image message; the shared caption rides on the first one so the computer
     * receives (and stores) it exactly once and never drops it.
     */
    @Synchronized
    fun sendImages(images: List<PreparedImage>, caption: String?): Int {
        val usable = images.filter { it.bytes.isNotEmpty() && it.bytes.size <= MAX_IMAGE_BYTES }
        if (usable.isEmpty()) return 0
        val sharedCaption = cleanCaption(caption)
        usable.forEachIndexed { index, image ->
            val message = buildImageMessage(
                bytes = image.bytes,
                mimeType = image.mimeType,
                fileName = image.fileName,
                caption = if (index == 0) sharedCaption else null,
            )
            sendLocalMessageLocked(message)
        }
        return usable.size
    }

    /** Send one arbitrary file (md / doc / ppt / pdf ...) as a `file` message. */
    @Synchronized
    fun sendFile(bytes: ByteArray, mimeType: String?, fileName: String?, caption: String? = null): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_FILE_BYTES) return false
        val id = UUID.randomUUID().toString()
        val message = ChatMessage(
            id = id,
            role = "user",
            text = "",
            ts = System.currentTimeMillis(),
            seq = null,
            clientMsgId = id,
            clientId = clientId,
            status = MessageStatus.SENDING,
            kind = "file",
            mediaType = mimeType?.takeIf { it.isNotBlank() } ?: "application/octet-stream",
            fileName = fileName?.trim()?.take(120)?.takeIf { it.isNotEmpty() } ?: "file",
            imageBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            caption = cleanCaption(caption),
        )
        sendLocalMessageLocked(message)
        return true
    }

    private fun cleanCaption(raw: String?): String? =
        raw?.trim()?.take(MAX_CAPTION_CHARS)?.takeIf { it.isNotEmpty() }

    private fun buildImageMessage(
        bytes: ByteArray,
        mimeType: String,
        fileName: String?,
        caption: String?,
    ): ChatMessage {
        val id = UUID.randomUUID().toString()
        return ChatMessage(
            id = id,
            role = "user",
            text = "",
            ts = System.currentTimeMillis(),
            seq = null,
            clientMsgId = id,
            clientId = clientId,
            status = MessageStatus.SENDING,
            kind = "image",
            mediaType = mimeType,
            fileName = fileName?.take(120),
            imageBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            caption = caption,
        )
    }

    private fun sendLocalMessageLocked(message: ChatMessage) {
        setMessagesLocked(_messages.value + message)
        val ws = socket
        if (ws != null && _connection.value == ConnectionState.CONNECTED) {
            val obj = payloadForMessage(message)
            if (obj == null) {
                markMessageFailedLocked(message.id)
                return
            }
            val ok = try {
                ws.send(obj.toString())
            } catch (_: Exception) {
                false
            }
            if (!ok) markMessageFailedLocked(message.id)
        } else {
            markMessageFailedLocked(message.id)
            if (!authFailed) connect()
        }
    }

    private fun payloadForMessage(message: ChatMessage): JSONObject? {
        val id = message.clientMsgId ?: message.id
        val obj = JSONObject().put("id", id)
        return if (message.kind == "image" || message.kind == "file") {
            val data = message.imageBase64 ?: return null
            obj.put("type", message.kind)
                .put("mime", message.mediaType ?: if (message.kind == "image") "image/jpeg" else "application/octet-stream")
                .put("name", message.fileName ?: "")
                .put("data", data)
                // The computer plugin reads the caption from payload.text
                // (limit 500 chars); also send caption for protocol-compatible peers.
                .put("text", message.caption ?: "")
                .put("caption", message.caption ?: "")
        } else {
            obj.put("type", "send").put("text", message.text)
        }
    }

    @Synchronized
    fun retryMessage(id: String) {
        val current = _messages.value.toMutableList()
        val index = current.indexOfFirst { it.id == id || it.clientMsgId == id }
        if (index < 0) return
        val message = current[index]
        if (message.seq != null) return
        current[index] = message.copy(status = MessageStatus.SENDING)
        setMessagesLocked(current)
        val payload = payloadForMessage(message)
        if (payload == null) {
            markMessageFailedLocked(id)
            return
        }
        val ws = socket
        if (ws != null && _connection.value == ConnectionState.CONNECTED) {
            val ok = try {
                ws.send(payload.toString())
            } catch (_: Exception) {
                false
            }
            if (!ok) markMessageFailedLocked(id)
        } else if (!authFailed) {
            connect()
        } else {
            markMessageFailedLocked(id)
        }
    }

    @Synchronized
    fun applyContact(newContact: Contact) {
        val old = _contact.value
        _contact.value = newContact
        if (old.address != newContact.address || old.token != newContact.token || old.allowSelfSigned != newContact.allowSelfSigned) {
            reconnectJob?.cancel()
            reconnectJob = null
            authFailed = false
            reconnectAttempt = 0
            _lastError.value = null
            stopSocketLocked()
            _connection.value = ConnectionState.DISCONNECTED
            connect()
        }
    }

    @Synchronized
    fun markRead() {
        if (_unread.value != 0) setUnreadLocked(0)
    }

    @Synchronized
    fun closeForever() {
        manualClose = true
        reconnectJob?.cancel()
        reconnectJob = null
        stopSocketLocked()
        _connection.value = ConnectionState.DISCONNECTED
    }

    fun clearError() {
        _lastError.value = null
    }

    private fun stopSocketLocked() {
        val ws = socket
        socket = null
        connecting = false
        if (ws != null) {
            try {
                ws.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun sendAuthLocked(ws: WebSocket) {
        val obj = JSONObject()
            .put("type", "auth")
            .put("token", _contact.value.token)
            .put("clientId", clientId)
            .put("protocol", 1)
        val ok = try {
            ws.send(obj.toString())
        } catch (_: Exception) {
            false
        }
        if (!ok) {
            try {
                ws.cancel()
            } catch (_: Exception) {
            }
        }
    }

    private fun handleIncomingLocked(text: String) {
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }
        when (json.optString("type", "")) {
            "auth_ok" -> handleAuthOkLocked(json)
            "message" -> handleMessageLocked(json)
            "ack" -> handleAckLocked(json)
            "status" -> handleStatusLocked(json)
            "sync_done" -> handleSyncDoneLocked(json)
            "error" -> handleErrorLocked(json)
            "pong" -> Unit
        }
    }

    private fun handleAuthOkLocked(json: JSONObject) {
        authFailed = false
        reconnectAttempt = 0
        _connection.value = ConnectionState.CONNECTED
        val name = json.optString("name", "").trim()
        if (name.isNotEmpty()) _serverName.value = name
        _lastError.value = null
        syncInProgress = true
        resendAfterSync = true
        val ws = socket ?: return
        val sync = JSONObject().put("type", "sync").put("after", lastSeqLocked())
        try {
            ws.send(sync.toString())
        } catch (_: Exception) {
        }
    }

    private fun handleMessageLocked(json: JSONObject) {
        val seq = json.optLong("seq", -1L)
        if (seq <= 0) return
        val role = json.optString("role", "")
        if (role != "user" && role != "assistant") return
        val kind = json.optString("kind", "text").let {
            when (it) {
                "image" -> "image"
                "file" -> "file"
                else -> "text"
            }
        }
        val rawText = json.optString("text", "")
        if (kind == "text" && rawText.isEmpty()) return
        val ts = json.optLong("ts", System.currentTimeMillis())
        val clientMsgId = json.optString("clientMsgId", "").ifBlank { null }
        val remoteClientId = json.optString("clientId", "").ifBlank { null }
        val mediaType = json.optString("mediaType", json.optString("mime", "")).ifBlank { null }
        val fileName = json.optString("name", "").ifBlank { null }
        val imageData = json.optString("data", "").ifBlank { null }
        val caption = json.optString("caption", "").ifBlank { null }
        val fallbackLabel = when (kind) {
            "image" -> "[图片]"
            "file" -> fileName ?: "[文件]"
            else -> ""
        }
        val displayText = if (kind != "text" && rawText.isEmpty()) fallbackLabel else rawText
        val hasMedia = kind == "image" || kind == "file"

        val current = _messages.value.toMutableList()
        var index = current.indexOfFirst { it.seq == seq }
        if (index < 0 && clientMsgId != null) {
            index = current.indexOfFirst { it.clientMsgId == clientMsgId }
        }
        var isNew = false
        if (index >= 0) {
            val old = current[index]
            current[index] = old.copy(
                role = role,
                text = displayText,
                ts = ts,
                seq = seq,
                clientMsgId = clientMsgId ?: old.clientMsgId,
                clientId = remoteClientId ?: old.clientId,
                status = MessageStatus.SENT,
                kind = kind,
                mediaType = if (hasMedia) mediaType ?: old.mediaType else null,
                fileName = if (hasMedia) fileName ?: old.fileName else null,
                imageBase64 = if (hasMedia) imageData ?: old.imageBase64 else null,
                caption = if (hasMedia) caption ?: old.caption else null,
            )
        } else {
            isNew = true
            current.add(
                ChatMessage(
                    id = clientMsgId ?: "s-$seq",
                    role = role,
                    text = displayText,
                    ts = ts,
                    seq = seq,
                    clientMsgId = clientMsgId,
                    clientId = remoteClientId,
                    status = MessageStatus.SENT,
                    kind = kind,
                    mediaType = if (hasMedia) mediaType else null,
                    fileName = if (hasMedia) fileName else null,
                    imageBase64 = if (hasMedia) imageData else null,
                    caption = if (hasMedia) caption else null,
                )
            )
        }
        val normalized = setMessagesLocked(current)
        val target = normalized.firstOrNull { it.seq == seq } ?: return

        if (isNew && !isChatActive(_contact.value.id)) {
            if (syncInProgress && !storage.wasSynced(_contact.value.id)) {
                // First pairing: replaying old history must not create a fake
                // unread pile or a wall of notifications.
            } else {
                setUnreadLocked(_unread.value + 1)
                try {
                    onNewMessage(_contact.value, target, _unread.value)
                } catch (_: Exception) {
                    // A notification failure must never break message syncing.
                }
            }
        }
    }

    private fun handleAckLocked(json: JSONObject) {
        val id = json.optString("id", "")
        if (id.isEmpty()) return
        val seq = json.optLong("seq", -1L)
        val ts = json.optLong("ts", System.currentTimeMillis())
        val current = _messages.value.toMutableList()
        val index = current.indexOfFirst { it.clientMsgId == id }
        if (index < 0) return
        val old = current[index]
        current[index] = old.copy(
            seq = if (seq > 0) seq else old.seq,
            ts = ts,
            status = MessageStatus.SENT,
        )
        setMessagesLocked(current)
    }

    private fun handleStatusLocked(json: JSONObject) {
        val name = json.optString("name", "").trim()
        if (name.isNotEmpty()) _serverName.value = name
        _onlineClients.value = json.optInt("online", 0)
        _generating.value = json.optBoolean("generating", false)
    }

    private fun handleSyncDoneLocked(json: JSONObject) {
        syncInProgress = false
        if (!storage.wasSynced(_contact.value.id)) {
            storage.setSynced(_contact.value.id, true)
            setUnreadLocked(0)
        }
        if (resendAfterSync) {
            resendAfterSync = false
            resendPendingLocked()
        }
    }

    private fun handleErrorLocked(json: JSONObject) {
        val message = json.optString("message", "连接出错")
        val code = json.optString("code", "")
        val id = json.optString("id", "").ifBlank { null }
        if (id != null) markMessageFailedLocked(id)
        if (code == "auth_failed" || code == "auth_required" || code == "token_reset") {
            authFailed = true
            _connection.value = ConnectionState.AUTH_FAILED
            _lastError.value = message
        } else {
            _lastError.value = message
        }
    }

    private fun resendPendingLocked() {
        val ws = socket ?: return
        if (_connection.value != ConnectionState.CONNECTED) return
        val pending = _messages.value.filter {
            it.role == "user" && it.seq == null && it.clientMsgId != null && it.status != MessageStatus.SENT
        }
        if (pending.isEmpty()) return
        val current = _messages.value.toMutableList()
        for (message in pending) {
            val index = current.indexOfFirst { it.id == message.id }
            if (index >= 0) current[index] = current[index].copy(status = MessageStatus.SENDING)
        }
        setMessagesLocked(current)
        for (message in pending) {
            val obj = payloadForMessage(message)
            if (obj == null) {
                markMessageFailedLocked(message.id)
                continue
            }
            val ok = try {
                ws.send(obj.toString())
            } catch (_: Exception) {
                false
            }
            if (!ok) {
                markMessageFailedLocked(message.id)
                break
            }
        }
    }

    private fun markMessageFailedLocked(id: String) {
        val current = _messages.value.toMutableList()
        val index = current.indexOfFirst { it.id == id || it.clientMsgId == id }
        if (index < 0) return
        val old = current[index]
        if (old.seq != null || old.status == MessageStatus.FAILED) return
        current[index] = old.copy(status = MessageStatus.FAILED)
        setMessagesLocked(current)
    }

    private fun markPendingFailedLocked() {
        val current = _messages.value.toMutableList()
        var changed = false
        for (i in current.indices) {
            val message = current[i]
            if (message.seq == null && message.status == MessageStatus.SENDING) {
                current[i] = message.copy(status = MessageStatus.FAILED)
                changed = true
            }
        }
        if (changed) {
            setMessagesLocked(current)
        }
    }

    private fun scheduleReconnectLocked() {
        if (manualClose || authFailed) return
        reconnectAttempt += 1
        _connection.value = ConnectionState.RECONNECTING
        val exponent = min(reconnectAttempt - 1, 4)
        val delayMs = min(15_000L, 1_000L * (1L shl exponent))
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(delayMs)
            connect()
        }
    }

    private fun lastSeqLocked(): Long = _messages.value.maxOfOrNull { it.seq ?: 0L } ?: 0L

    private fun setUnreadLocked(value: Int) {
        val next = value.coerceAtLeast(0)
        _unread.value = next
        storage.saveUnread(_contact.value.id, next)
    }

    private fun setMessagesLocked(list: List<ChatMessage>): List<ChatMessage> {
        val normalized = pruneImageData(sortMessages(list).takeLast(Storage.MAX_LOCAL_MESSAGES))
        _messages.value = normalized
        storage.saveMessages(_contact.value.id, normalized)
        return normalized
    }

    private fun normalizeWsUrl(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "ws://$s"
        s = when {
            s.startsWith("http://", ignoreCase = true) -> "ws://" + s.substring(7)
            s.startsWith("https://", ignoreCase = true) -> "wss://" + s.substring(8)
            else -> s
        }
        if (!s.startsWith("ws://", ignoreCase = true) && !s.startsWith("wss://", ignoreCase = true)) return null
        val schemeEnd = s.indexOf("://") + 3
        val rest = s.substring(schemeEnd)
        if (!rest.contains('/')) s += "/"
        return s
    }
}
