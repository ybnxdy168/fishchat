package com.fishchat.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/**
 * After Android replaces this package, restart the background connection so the
 * user does not have to reopen the app just to keep receiving messages.
 */
class UpdateRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        ChatManager.init(context.applicationContext)
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FishChatService::class.java),
            )
        } catch (_: Exception) {
            // Android may refuse a background service start. Opening the app
            // runs the same init/reconnect path again.
        }
    }
}
