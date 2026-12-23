package com.fishchat.app

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    AUTHENTICATING,
    CONNECTED,
    RECONNECTING,
    AUTH_FAILED,
}

enum class MessageStatus {
    SENDING,
    SENT,
    FAILED,
}

data class Contact(
    val id: String,
    val name: String,
    val address: String,
    val token: String,
    val allowSelfSigned: Boolean = false,
)

data class ChatMessage(
    val id: String,
    val role: String,
    val text: String,
    val ts: Long,
    val seq: Long? = null,
    val clientMsgId: String? = null,
    val clientId: String? = null,
    val status: MessageStatus = MessageStatus.SENT,
    val kind: String = "text",
    val mediaType: String? = null,
    val fileName: String? = null,
    val imageBase64: String? = null,
    val caption: String? = null,
)

/** Everything a local text search should look at for one message. */
fun ChatMessage.searchableText(): String = buildString {
    if (text.isNotBlank()) append(text)
    if (!caption.isNullOrBlank()) {
        if (isNotEmpty()) append('\n')
        append(caption)
    }
    if (!fileName.isNullOrBlank()) {
        if (isNotEmpty()) append('\n')
        append(fileName)
    }
}

/** Server messages sort by seq; locally pending messages stay at the bottom. */
fun sortMessages(list: List<ChatMessage>): List<ChatMessage> =
    list.sortedWith(
        compareBy<ChatMessage>(
            { it.seq ?: Long.MAX_VALUE },
            { if (it.seq == null) it.ts else 0L },
        )
    )

/**
 * Keep the newest image payloads only. Old images remain as placeholders so a
 * long-lived chat cannot turn SharedPreferences and memory into a photo store.
 */
fun pruneImageData(list: List<ChatMessage>, keep: Int = MAX_IMAGES_WITH_DATA): List<ChatMessage> {
    var remainingImages = keep
    var remainingFiles = MAX_FILES_WITH_DATA
    val out = list.toMutableList()
    for (i in out.indices.reversed()) {
        val message = out[i]
        if (message.imageBase64 == null) continue
        if (message.kind != "image" && message.kind != "file") continue
        val pending = message.seq == null && message.status != MessageStatus.SENT
        if (pending) continue
        if (message.kind == "image") {
            if (remainingImages > 0) {
                remainingImages -= 1
                continue
            }
            out[i] = message.copy(
                imageBase64 = null,
                text = message.text.ifBlank { "[图片]" },
            )
        } else {
            if (remainingFiles > 0) {
                remainingFiles -= 1
                continue
            }
            out[i] = message.copy(
                imageBase64 = null,
                text = message.text.ifBlank { "[文件] ${message.fileName ?: ""}".trim() },
            )
        }
    }
    return out
}

const val MAX_IMAGES_WITH_DATA = 20
const val MAX_IMAGE_BYTES = 2 * 1024 * 1024
const val MAX_FILES_WITH_DATA = 10
const val MAX_FILE_BYTES = 5 * 1024 * 1024
/** The computer side keeps caption text at 500 chars; never send more than it keeps. */
const val MAX_CAPTION_CHARS = 500
