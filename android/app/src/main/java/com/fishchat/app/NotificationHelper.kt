package com.fishchat.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Message notifications and the silent foreground-service notification. */
class NotificationHelper(private val context: Context) {
    init {
        createChannels()
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // A fresh channel id gives the message channel a clean HIGH importance
        // even if the user or an older build had silenced the previous one.
        manager.deleteNotificationChannel("fishchat_messages")
        manager.deleteNotificationChannel("fishchat_messages_v2")
        val messages = NotificationChannel(
            CHANNEL_MESSAGES,
            "FishChat消息（顶部弹窗）",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "收到电脑端新消息时提醒并弹窗"
            enableVibration(true)
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(true)
        }
        val service = NotificationChannel(
            CHANNEL_SERVICE,
            "FishChat后台连接",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持和电脑端的连接，用来接收消息"
            setShowBadge(false)
        }
        manager.createNotificationChannel(messages)
        manager.createNotificationChannel(service)
    }

    private fun canNotify(): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun status(): NotificationStatus {
        val appEnabled = canNotify()
        val channelHigh = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager?.getNotificationChannel(CHANNEL_MESSAGES)
            channel?.importance == NotificationManager.IMPORTANCE_HIGH
        } else {
            true
        }
        return NotificationStatus(appEnabled, channelHigh)
    }

    fun showMessage(contact: Contact, message: ChatMessage, unreadCount: Int) {
        if (!canNotify()) return
        val text = when {
            message.kind == "image" -> message.text.ifBlank { "[图片/表情包]" }
            else -> message.text
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_CONTACT, contact.id)
        }
        val pending = PendingIntent.getActivity(
            context,
            contact.id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(contact.name)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setWhen(message.ts)
            .setShowWhen(true)
            .setNumber(unreadCount.coerceAtLeast(1))
        if (unreadCount > 1) {
            builder.setSubText("$unreadCount 条未读")
        }
        try {
            NotificationManagerCompat.from(context).notify(messageNotificationId(contact.id), builder.build())
        } catch (_: SecurityException) {
        }
    }

    fun cancel(contactId: String) {
        try {
            NotificationManagerCompat.from(context).cancel(messageNotificationId(contactId))
        } catch (_: Exception) {
        }
    }

    fun buildServiceNotification(): Notification {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("FishChat")
            .setContentText("正在接收电脑端消息")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun messageNotificationId(contactId: String): Int =
        MESSAGE_ID_BASE + (contactId.hashCode() and 0x7fffffff) % 100000

    companion object {
        const val CHANNEL_MESSAGES = "fishchat_messages_v3"
        const val CHANNEL_SERVICE = "fishchat_service"
        const val SERVICE_NOTIFICATION_ID = 1001
        private const val MESSAGE_ID_BASE = 20000
    }
}

data class NotificationStatus(
    val appEnabled: Boolean,
    val channelHigh: Boolean,
) {
    val ready: Boolean get() = appEnabled && channelHigh
}
