package com.fishchat.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class MainActivity : ComponentActivity() {
    private val pendingOpenContact = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ChatManager.init(applicationContext)
        consumeOpenIntent(intent)
        requestNotificationPermissionIfNeeded()
        requestIgnoreBatteryOptimizationIfNeeded()
        startChatService()
        enableEdgeToEdge()
        setContent {
            val requestedChat = pendingOpenContact.value
            FishChatTheme {
                FishChatApp(
                    openContactId = requestedChat,
                    onOpenConsumed = { pendingOpenContact.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeOpenIntent(intent)
    }

    private fun consumeOpenIntent(intent: Intent?) {
        if (intent == null) return
        val contactId = intent.getStringExtra(EXTRA_OPEN_CONTACT)?.takeIf { it.isNotBlank() }
        if (contactId != null) {
            pendingOpenContact.value = contactId
            intent.removeExtra(EXTRA_OPEN_CONTACT)
        }
        val data = intent.data
        if (data != null &&
            "fishchat".equals(data.scheme, ignoreCase = true) &&
            "pair".equals(data.host, ignoreCase = true)
        ) {
            val info = PairingQr.parse(data.toString())
            if (info != null) {
                val contact = ChatManager.pairContact(info)
                pendingOpenContact.value = contact.id
            } else {
                Toast.makeText(this, "二维码不是FishChat的配对码", Toast.LENGTH_SHORT).show()
            }
            intent.data = null
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun requestIgnoreBatteryOptimizationIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val prefs = getSharedPreferences("fishchat", Context.MODE_PRIVATE)
        if (prefs.getBoolean("asked_battery_optimization", false)) return
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (power?.isIgnoringBatteryOptimizations(packageName) == true) return
        prefs.edit().putBoolean("asked_battery_optimization", true).apply()
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName"),
                ),
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                // The system may not expose this screen; the service still runs while in foreground.
            }
        }
    }

    private fun startChatService() {
        try {
            ContextCompat.startForegroundService(this, Intent(this, FishChatService::class.java))
        } catch (_: Exception) {
            // The chat still works in the foreground if the OS refuses the service.
        }
    }

    override fun onResume() {
        super.onResume()
        ChatManager.setAppForeground(true)
        ChatManager.reconnectAll()
        startChatService()
    }

    override fun onPause() {
        super.onPause()
        ChatManager.setAppForeground(false)
    }

    companion object {
        const val EXTRA_OPEN_CONTACT = "com.fishchat.app.OPEN_CONTACT"
        private const val REQUEST_NOTIFICATIONS = 1001
    }
}

@Composable
private fun FishChatApp(
    openContactId: String? = null,
    onOpenConsumed: () -> Unit = {},
) {
    var currentChatId by rememberSaveable { mutableStateOf<String?>(null) }
    var showDiary by rememberSaveable { mutableStateOf(false) }
    val contacts by ChatManager.contacts.collectAsStateWithLifecycle()

    LaunchedEffect(openContactId) {
        if (!openContactId.isNullOrBlank()) {
            currentChatId = openContactId
            showDiary = false
            onOpenConsumed()
        }
    }

    val activeId = currentChatId
    if (showDiary) {
        DiaryScreen(onBack = { showDiary = false })
    } else if (activeId == null) {
        ContactsScreen(
            onOpenChat = { currentChatId = it },
            onOpenDiary = { showDiary = true },
        )
    } else {
        val contact = contacts.firstOrNull { it.id == activeId }
        if (contact == null) {
            LaunchedEffect(activeId) { currentChatId = null }
            Box(Modifier.fillMaxSize())
        } else {
            ChatScreen(contact = contact, onBack = { currentChatId = null })
        }
    }
}
