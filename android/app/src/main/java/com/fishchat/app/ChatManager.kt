package com.fishchat.app

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide owner of contacts and their WebSocket sessions.
 *
 * Each contact keeps its own connection, history, unread counter and reconnect
 * loop, so two computers can be paired at once without sharing sequence numbers
 * or messages.
 */
object ChatManager {
    private var initialized = false
    private lateinit var storage: Storage
    private lateinit var notificationHelper: NotificationHelper
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessions = ConcurrentHashMap<String, ChatSession>()

    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    private val _onlineCount = MutableStateFlow(0)
    val onlineCount: StateFlow<Int> = _onlineCount.asStateFlow()

    private var appContext: Context? = null
    private var drafts: android.content.SharedPreferences? = null

    @Volatile
    private var activeChatId: String? = null

    @Volatile
    private var foreground = false

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        storage = Storage(app)
        notificationHelper = NotificationHelper(app)
        appContext = app
        drafts = app.getSharedPreferences("fishchat_drafts", Context.MODE_PRIVATE)
        val clientId = storage.clientId()
        val loaded = storage.loadContacts()
        _contacts.value = loaded
        for (contact in loaded) {
            putSession(contact, createSession(contact, clientId))
        }
        initialized = true
        registerNetworkCallback(app)
        syncServiceState()
        for (contact in loaded) {
            sessions[contact.id]?.connect()
        }
    }

    private fun putSession(contact: Contact, session: ChatSession) {
        sessions[contact.id] = session
        scope.launch {
            session.connection.collect { recomputeOnline() }
        }
    }

    private fun recomputeOnline() {
        _onlineCount.value = sessions.values.count { it.connection.value == ConnectionState.CONNECTED }
    }

    /**
     * Keeps the foreground service alive only while at least one fish is
     * online. 当所有鱼都不在线时把后台常驻通知收掉，等重新连上再起。
     */
    private fun syncServiceState() {
        val app = appContext ?: return
        scope.launch {
            _onlineCount.collect { count ->
                if (count > 0) {
                    try {
                        ContextCompat.startForegroundService(app, Intent(app, FishChatService::class.java))
                    } catch (_: Exception) {
                    }
                } else if (_contacts.value.isNotEmpty()) {
                    delay(10_000)
                    if (_onlineCount.value == 0) {
                        app.stopService(Intent(app, FishChatService::class.java))
                    }
                } else {
                    app.stopService(Intent(app, FishChatService::class.java))
                }
            }
        }
    }

    fun loadDraft(contactId: String): String = drafts?.getString(contactId, "") ?: ""

    fun saveDraft(contactId: String, text: String) {
        drafts?.edit()?.putString(contactId, text)?.apply()
    }

    private fun createSession(contact: Contact, clientId: String): ChatSession =
        ChatSession(
            initialContact = contact,
            storage = storage,
            clientId = clientId,
            scope = scope,
            isChatActive = { id -> foreground && activeChatId == id },
            onNewMessage = { sender, message, unread ->
                notificationHelper.showMessage(sender, message, unread)
            },
        )

    fun session(contactId: String): ChatSession? = sessions[contactId]

    /**
     * Keyword search for one conversation. It walks everything saved in local
     * storage (not only the loaded window) and merges the live session so
     * pending messages still show up. Newest result first.
     */
    fun searchMessages(contactId: String, query: String): List<ChatMessage> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val merged = LinkedHashMap<String, ChatMessage>()
        if (::storage.isInitialized) {
            for (message in storage.searchMessages(contactId, needle)) {
                merged[message.id] = message
            }
        }
        val live = sessions[contactId]?.messages?.value.orEmpty()
        for (message in live) {
            if (message.searchableText().contains(needle, ignoreCase = true)) {
                merged[message.id] = message
            }
        }
        return merged.values.sortedWith(
            compareByDescending<ChatMessage> { it.ts }.thenByDescending { it.seq ?: 0L }
        )
    }

    fun notificationStatus(): NotificationStatus =
        if (::notificationHelper.isInitialized) {
            notificationHelper.status()
        } else {
            NotificationStatus(appEnabled = false, channelHigh = false)
        }

    fun addContact(contact: Contact) {
        if (sessions.containsKey(contact.id)) return
        val list = _contacts.value + contact
        _contacts.value = list
        storage.saveContacts(list)
        val session = createSession(contact, storage.clientId())
        putSession(contact, session)
        session.connect()
    }

    fun updateContact(contact: Contact) {
        val list = _contacts.value.map { if (it.id == contact.id) contact else it }
        _contacts.value = list
        storage.saveContacts(list)
        sessions[contact.id]?.applyContact(contact)
    }

    /**
     * A QR code carries the computer's name, address and token. Reuse a contact
     * with the same name so scanning a new address updates it instead of
     * leaving duplicate entries behind.
     */
    fun pairContact(info: PairingInfo): Contact {
        val existing = _contacts.value.firstOrNull { it.name == info.name }
        val contact = if (existing != null) {
            existing.copy(
                address = info.address,
                token = info.token,
                allowSelfSigned = info.allowSelfSigned,
            )
        } else {
            Contact(
                id = UUID.randomUUID().toString(),
                name = info.name,
                address = info.address,
                token = info.token,
                allowSelfSigned = info.allowSelfSigned,
            )
        }
        if (existing != null) updateContact(contact) else addContact(contact)
        return contact
    }

    fun removeContact(contactId: String) {
        if (activeChatId == contactId) activeChatId = null
        sessions.remove(contactId)?.closeForever()
        if (::notificationHelper.isInitialized) notificationHelper.cancel(contactId)
        storage.removeContactData(contactId)
        drafts?.edit()?.remove(contactId)?.apply()
        val list = _contacts.value.filterNot { it.id == contactId }
        _contacts.value = list
        storage.saveContacts(list)
    }

    fun openChat(contactId: String?) {
        activeChatId = contactId
        if (contactId != null) {
            sessions[contactId]?.markRead()
            if (::notificationHelper.isInitialized) notificationHelper.cancel(contactId)
        }
    }

    fun isChatActive(contactId: String): Boolean = foreground && activeChatId == contactId

    fun setAppForeground(value: Boolean) {
        foreground = value
    }

    fun reconnectAll() {
        for (session in sessions.values) {
            session.reconnectNow()
        }
    }

    private fun registerNetworkCallback(context: Context) {
        try {
            val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    reconnectAll()
                }
            }
            manager.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (_: Exception) {
            // Not fatal: the per-session backoff timer still reconnects.
        }
    }
}
