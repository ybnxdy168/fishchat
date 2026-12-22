package com.fishchat.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    @Volatile
    private var activeChatId: String? = null

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val app = context.applicationContext
        storage = Storage(app)
        notificationHelper = NotificationHelper(app)
        val clientId = storage.clientId()
        val loaded = storage.loadContacts()
        _contacts.value = loaded
        for (contact in loaded) {
            sessions[contact.id] = createSession(contact, clientId)
        }
        initialized = true
        registerNetworkCallback(app)
        for (contact in loaded) {
            sessions[contact.id]?.connect()
        }
    }

    private fun createSession(contact: Contact, clientId: String): ChatSession =
        ChatSession(
            initialContact = contact,
            storage = storage,
            clientId = clientId,
            scope = scope,
            isChatActive = { id -> activeChatId == id },
            onNewMessage = { sender, message, unread ->
                notificationHelper.showMessage(sender, message, unread)
            },
        )

    fun session(contactId: String): ChatSession? = sessions[contactId]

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
        sessions[contact.id] = session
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

    fun isChatActive(contactId: String): Boolean = activeChatId == contactId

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
