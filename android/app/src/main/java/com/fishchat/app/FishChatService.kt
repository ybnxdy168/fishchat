package com.fishchat.app

import android.app.Service
import android.content.Intent
import android.os.IBinder

/**
 * Keeps the process alive in the background so the WebSocket connections can
 * receive messages and post notifications. ChatManager still owns the actual
 * connections; this service only holds the foreground slot.
 */
class FishChatService : Service() {
    private var helper: NotificationHelper? = null

    override fun onCreate() {
        super.onCreate()
        ChatManager.init(applicationContext)
        helper = NotificationHelper(this)
        try {
            startForeground(
                NotificationHelper.SERVICE_NOTIFICATION_ID,
                helper!!.buildServiceNotification(),
            )
        } catch (_: Exception) {
            // If the OS refuses the foreground slot, the in-app chat still works.
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ChatManager.reconnectAll()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
