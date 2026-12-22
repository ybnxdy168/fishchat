package com.fishchat.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class Storage(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fishchat_store", Context.MODE_PRIVATE)

    @Synchronized
    fun clientId(): String {
        val existing = prefs.getString(KEY_CLIENT_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_CLIENT_ID, created).apply()
        return created
    }

    @Synchronized
    fun loadContacts(): List<Contact> {
        val out = mutableListOf<Contact>()
        val raw = prefs.getString(KEY_CONTACTS, "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                val address = obj.optString("address", "").trim()
                val token = obj.optString("token", "").trim()
                val allowSelfSigned = obj.optBoolean("allowSelfSigned", false)
                if (id.isEmpty() || name.isEmpty() || address.isEmpty() || token.isEmpty()) continue
                out.add(
                    Contact(
                        id = id,
                        name = name,
                        address = address,
                        token = token,
                        allowSelfSigned = allowSelfSigned,
                    )
                )
            }
        } catch (_: Exception) {
            // A corrupt store behaves like an empty one; pairing again repairs it.
        }
        return out
    }

    @Synchronized
    fun saveContacts(contacts: List<Contact>) {
        val array = JSONArray()
        for (contact in contacts) {
            array.put(
                JSONObject()
                    .put("id", contact.id)
                    .put("name", contact.name)
                    .put("address", contact.address)
                    .put("token", contact.token)
                    .put("allowSelfSigned", contact.allowSelfSigned)
            )
        }
        prefs.edit().putString(KEY_CONTACTS, array.toString()).apply()
    }

    @Synchronized
    fun loadMessages(contactId: String): List<ChatMessage> {
        val out = mutableListOf<ChatMessage>()
        val raw = prefs.getString(messagesKey(contactId), "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val message = parseStoredMessage(obj, includeImageData = true) ?: continue
                out.add(message)
            }
        } catch (_: Exception) {
            // Ignore a torn local cache; the server still has the durable history.
        }
        return pruneImageData(sortMessages(out.takeLast(MAX_LOCAL_MESSAGES)))
    }

    /**
     * Search every message saved for a contact in SharedPreferences, including
     * entries older than the loaded window. Image payloads are skipped so a
     * search never drags base64 photos through memory.
     */
    @Synchronized
    fun searchMessages(contactId: String, query: String): List<ChatMessage> {
        val needle = query.trim()
        if (needle.isEmpty()) return emptyList()
        val out = mutableListOf<ChatMessage>()
        val raw = prefs.getString(messagesKey(contactId), "[]") ?: "[]"
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val message = parseStoredMessage(obj, includeImageData = false) ?: continue
                if (message.searchableText().contains(needle, ignoreCase = true)) {
                    out.add(message)
                }
            }
        } catch (_: Exception) {
            // A torn cache yields partial search results instead of a crash.
        }
        return out
    }

    private fun parseStoredMessage(obj: JSONObject, includeImageData: Boolean): ChatMessage? {
        val role = obj.optString("role", "").let { if (it == "user" || it == "assistant") it else "assistant" }
        val kind = obj.optString("kind", "text").let { if (it == "image") "image" else "text" }
        val text = obj.optString("text", "")
        if (kind != "image" && text.isEmpty()) return null
        val seqRaw = obj.optLong("seq", -1L)
        val seq = if (seqRaw > 0) seqRaw else null
        val rawStatus = obj.optString("status", MessageStatus.SENT.name)
        var status = try {
            MessageStatus.valueOf(rawStatus)
        } catch (_: Exception) {
            MessageStatus.SENT
        }
        // A message left in SENDING when the process died may or may not
        // have reached the computer. Showing it as failed is honest, and
        // the resend dedupe makes retrying safe.
        if (status == MessageStatus.SENDING) status = MessageStatus.FAILED
        val id = obj.optString("id", "").ifBlank {
            obj.optString("clientMsgId", "").ifBlank { seq?.let { "s-$it" } ?: UUID.randomUUID().toString() }
        }
        return ChatMessage(
            id = id,
            role = role,
            text = text,
            ts = obj.optLong("ts", System.currentTimeMillis()),
            seq = seq,
            clientMsgId = obj.optString("clientMsgId", "").ifBlank { null },
            clientId = obj.optString("clientId", "").ifBlank { null },
            status = status,
            kind = kind,
            mediaType = obj.optString("mediaType", "").ifBlank { null },
            fileName = obj.optString("name", "").ifBlank { null },
            imageBase64 = if (includeImageData) obj.optString("data", "").ifBlank { null } else null,
            caption = obj.optString("caption", "").ifBlank { null },
        )
    }

    @Synchronized
    fun saveMessages(contactId: String, messages: List<ChatMessage>) {
        val stored = pruneImageData(messages.takeLast(MAX_LOCAL_MESSAGES))
        val array = JSONArray()
        for (message in stored) {
            array.put(
                JSONObject()
                    .put("id", message.id)
                    .put("role", message.role)
                    .put("text", message.text)
                    .put("ts", message.ts)
                    .put("seq", message.seq ?: -1L)
                    .put("clientMsgId", message.clientMsgId ?: "")
                    .put("clientId", message.clientId ?: "")
                    .put("status", message.status.name)
                    .put("kind", message.kind)
                    .put("mediaType", message.mediaType ?: "")
                    .put("name", message.fileName ?: "")
                    .put("data", message.imageBase64 ?: "")
                    .put("caption", message.caption ?: "")
            )
        }
        prefs.edit().putString(messagesKey(contactId), array.toString()).apply()
    }

    @Synchronized
    fun loadUnread(contactId: String): Int = prefs.getInt(unreadKey(contactId), 0).coerceAtLeast(0)

    @Synchronized
    fun saveUnread(contactId: String, count: Int) {
        prefs.edit().putInt(unreadKey(contactId), count.coerceAtLeast(0)).apply()
    }

    @Synchronized
    fun wasSynced(contactId: String): Boolean = prefs.getBoolean(syncedKey(contactId), false)

    @Synchronized
    fun setSynced(contactId: String, value: Boolean) {
        prefs.edit().putBoolean(syncedKey(contactId), value).apply()
    }

    @Synchronized
    fun removeContactData(contactId: String) {
        prefs.edit()
            .remove(messagesKey(contactId))
            .remove(unreadKey(contactId))
            .remove(syncedKey(contactId))
            .apply()
    }

    private fun messagesKey(id: String) = "messages_$id"
    private fun unreadKey(id: String) = "unread_$id"
    private fun syncedKey(id: String) = "synced_$id"

    companion object {
        private const val KEY_CLIENT_ID = "client_id"
        private const val KEY_CONTACTS = "contacts"
        const val MAX_LOCAL_MESSAGES = 600
    }
}
