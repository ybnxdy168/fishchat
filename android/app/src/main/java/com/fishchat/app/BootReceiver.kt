package com.fishchat.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

/** Brings the connection service back after the phone reboots. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FishChatService::class.java),
            )
        } catch (_: Exception) {
            // Some ROMs block starting a foreground service from boot; the user can open the app.
        }
    }
}
