package com.fishchat.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.ViewGroup
import android.widget.ImageView
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactsScreen(onOpenChat: (String) -> Unit) {
    val contacts by ChatManager.contacts.collectAsStateWithLifecycle()
    var showEditor by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var updateBusy by remember { mutableStateOf(false) }
    var updatePrompt by remember { mutableStateOf<UpdatePrompt?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0) }
    var showScanMenu by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationStatus by remember { mutableStateOf(ChatManager.notificationStatus()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationStatus = ChatManager.notificationStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val handlePairing: (String) -> Unit = { contents ->
        val info = PairingQr.parse(contents)
        if (info == null) {
            scope.launch { snackbar.showSnackbar("二维码不是FishChat的配对码") }
        } else {
            val contact = ChatManager.pairContact(info)
            scope.launch { snackbar.showSnackbar("已连接：${contact.name}") }
            onOpenChat(contact.id)
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) handlePairing(contents)
    }
    val qrImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val contents = withContext(Dispatchers.IO) {
                    try {
                        decodeQrFromImage(context, uri)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (contents.isNullOrBlank()) {
                    snackbar.showSnackbar("这张图片里没有识别到二维码")
                } else {
                    handlePairing(contents)
                }
            }
        }
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setOrientationLocked(false)
                    .setBeepEnabled(false)
                    .setPrompt("对准电脑上的FishChat二维码"),
            )
        } else {
            scope.launch { snackbar.showSnackbar("需要相机权限才能扫码连接") }
        }
    }

    fun startCameraScan() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setOrientationLocked(false)
                    .setBeepEnabled(false)
                    .setPrompt("对准电脑上的FishChat二维码"),
            )
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun checkForUpdates() {
        if (updateBusy) return
        updateBusy = true
        scope.launch {
            val connected = contacts.filter {
                ChatManager.session(it.id)?.connection?.value == ConnectionState.CONNECTED
            }
            if (connected.isEmpty()) {
                updateBusy = false
                snackbar.showSnackbar("还没有连上的电脑，先等连接成功再检查更新")
                return@launch
            }
            val results = withContext(Dispatchers.IO) {
                connected.map { contact -> contact to UpdateClient.fetchInfo(contact) }
            }
            updateBusy = false
            val newest = results.mapNotNull { (contact, result) ->
                result.info?.let { contact to it }
            }.maxByOrNull { it.second.versionCode }
            if (newest == null) {
                val message = results.firstNotNullOfOrNull { it.second.message } ?: "电脑端没有配置更新包"
                snackbar.showSnackbar(message)
            } else if (newest.second.versionCode <= BuildConfig.VERSION_CODE) {
                snackbar.showSnackbar("已是最新版本（v${BuildConfig.VERSION_NAME}）")
            } else {
                updatePrompt = UpdatePrompt(newest.first, newest.second)
            }
        }
    }

    fun startDownload(prompt: UpdatePrompt) {
        if (downloading) return
        downloading = true
        downloadProgress = 0
        val info = prompt.info
        val contact = prompt.contact
        scope.launch {
            val destination = File(context.cacheDir, "updates/fishchat-update-${info.versionCode}.apk")
            val error = withContext(Dispatchers.IO) {
                UpdateClient.download(contact, info, destination) { percent ->
                    scope.launch { downloadProgress = percent }
                }
            }
            downloading = false
            if (error != null) {
                snackbar.showSnackbar(error)
            } else {
                updatePrompt = null
                val installError = openInstaller(context, destination)
                if (installError != null) {
                    snackbar.showSnackbar(installError)
                }
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("FishChat", fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (contacts.isEmpty()) "把电脑装进口袋" else "${contacts.size} 台电脑",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { showScanMenu = true }) {
                        Text("扫码")
                    }
                    TextButton(
                        onClick = { checkForUpdates() },
                        enabled = !updateBusy,
                    ) {
                        if (updateBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Text("更新")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                editingId = null
                showEditor = true
            }) {
                Icon(Icons.Default.Add, contentDescription = "添加电脑")
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            if (!notificationStatus.ready) {
                NotificationBanner(
                    status = notificationStatus,
                    onOpenSettings = { openNotificationSettings(context) },
                )
            }
            if (contacts.isEmpty()) {
                EmptyContacts(Modifier.weight(1f).fillMaxWidth())
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(contacts, key = { it.id }) { contact ->
                        ContactRow(
                            contact = contact,
                            onOpen = { onOpenChat(contact.id) },
                            onEdit = {
                                editingId = contact.id
                                showEditor = true
                            },
                            onDelete = { deletingId = contact.id },
                        )
                    }
                }
            }
        }
    }

    if (showEditor) {
        val existing = contacts.firstOrNull { it.id == editingId }
        ContactEditorDialog(
            existing = existing,
            onDismiss = { showEditor = false },
            onSave = { contact ->
                if (existing == null) ChatManager.addContact(contact) else ChatManager.updateContact(contact)
                showEditor = false
            },
        )
    }

    val deleting = contacts.firstOrNull { it.id == deletingId }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("删除联系人") },
            text = { Text("删除「${deleting.name}」后，这台手机上的本地聊天记录也会一起清掉。") },
            confirmButton = {
                TextButton(onClick = {
                    ChatManager.removeContact(deleting.id)
                    deletingId = null
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) { Text("取消") }
            },
        )
    }

    updatePrompt?.let { prompt ->
        val info = prompt.info
        AlertDialog(
            onDismissRequest = { if (!downloading) updatePrompt = null },
            title = { Text("发现新版本") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("当前版本：v${BuildConfig.VERSION_NAME}")
                    Text("新版本：v${info.versionName.ifBlank { info.versionCode.toString() }}（${info.versionCode}）")
                    Text("安装包大小：${formatBytes(info.size)}")
                    Text(
                        text = "从「${prompt.contact.name}」下载，下载完成后会打开系统安装界面。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (downloading) {
                        LinearProgressIndicator(
                            progress = { downloadProgress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = "正在下载… ${downloadProgress}%",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { startDownload(prompt) },
                    enabled = !downloading,
                ) {
                    Text(if (downloading) "下载中…" else "下载并安装")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (!downloading) updatePrompt = null },
                    enabled = !downloading,
                ) {
                    Text("取消")
                }
            },
        )
    }

    if (showScanMenu) {
        AlertDialog(
            onDismissRequest = { showScanMenu = false },
            title = { Text("扫码连接") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "不需要给相册全部权限：从相册选码只会通过系统照片选择器读取你选中的那一张，图片发送也一样。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = {
                            showScanMenu = false
                            startCameraScan()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("相机扫码")
                    }
                    TextButton(
                        onClick = {
                            showScanMenu = false
                            qrImagePicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("从相册选二维码图片")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScanMenu = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun NotificationBanner(status: NotificationStatus, onOpenSettings: () -> Unit) {
    val message = if (!status.appEnabled) {
        "新消息通知没有开启，收到消息时不会在屏幕顶部弹窗。"
    } else {
        "消息通知被设为静音或未开启弹窗。"
    }
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onOpenSettings) {
                Text("去开启")
            }
        }
    }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
            )
        } catch (_: Exception) {
        }
    }
}

private data class UpdatePrompt(
    val contact: Contact,
    val info: UpdateInfo,
)

private fun openInstaller(context: Context, apkFile: File): String? {
    if (!context.packageManager.canRequestPackageInstalls()) {
        return try {
            val settings = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(settings)
            "已下载更新包。请允许「FishChat」安装未知应用，然后回来再点一次「更新」。"
        } catch (_: Exception) {
            "请先在系统设置里允许「FishChat」安装未知应用，再点一次更新。"
        }
    }
    return try {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        null
    } catch (error: Exception) {
        "无法打开系统安装界面：${error.message ?: "未知错误"}"
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "未知"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) String.format("%.1f MB", mb) else "${bytes / 1024} KB"
}

@Composable
private fun EmptyContacts(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("🐟", fontSize = 56.sp)
            Spacer(Modifier.height(12.dp))
            Text("还没有电脑", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            Text(
                "点右下角的 +，填上电脑的地址和配对 token。\n电脑开着 DSH，手机就能连上你的对话。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 32.dp),
            )
        }
    }
}

@Composable
private fun ContactRow(
    contact: Contact,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val session = ChatManager.session(contact.id) ?: return
    val messages by session.messages.collectAsStateWithLifecycle()
    val connection by session.connection.collectAsStateWithLifecycle()
    val unread by session.unread.collectAsStateWithLifecycle()
    val generating by session.generating.collectAsStateWithLifecycle()
    var menuOpen by remember { mutableStateOf(false) }
    val last = messages.lastOrNull()
    val preview = last?.text?.replace('\n', ' ')?.take(60) ?: "还没有消息"

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpen),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(contact.name)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = contact.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ConnectionDot(connection)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = connectionLabel(connection, generating),
                        style = MaterialTheme.typography.labelSmall,
                        color = connectionColor(connection),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (last != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = formatClock(last.ts),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (unread > 0) {
                Spacer(Modifier.width(8.dp))
                UnreadBadge(unread)
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("编辑") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onEdit()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("删除") },
                        leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onDelete()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Avatar(name: String, size: Dp = 46.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.take(1).ifEmpty { "鱼" },
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}

@Composable
private fun ConnectionDot(state: ConnectionState) {
    Box(
        modifier = Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(connectionColor(state)),
    )
}

@Composable
private fun UnreadBadge(count: Int) {
    Box(
        modifier = Modifier
            .heightIn(min = 20.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.error)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onError,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ContactEditorDialog(
    existing: Contact?,
    onDismiss: () -> Unit,
    onSave: (Contact) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "我的电脑") }
    var address by rememberSaveable { mutableStateOf(existing?.address ?: "") }
    var token by rememberSaveable { mutableStateOf(existing?.token ?: "") }
    var allowSelfSigned by rememberSaveable { mutableStateOf(existing?.allowSelfSigned ?: false) }
    var showToken by rememberSaveable { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "添加电脑" else "编辑电脑") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        error = null
                    },
                    label = { Text("名称") },
                    placeholder = { Text("电脑 A / 电脑 B") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = {
                        address = it
                        error = null
                    },
                    label = { Text("地址") },
                    placeholder = { Text("100.64.0.10:8765") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = { Text("填 100.x:8765、ws://域名:端口 或 wss://域名:端口") },
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = {
                        token = it
                        error = null
                    },
                    label = { Text("配对 token") },
                    singleLine = true,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        TextButton(onClick = { showToken = !showToken }) {
                            Text(if (showToken) "隐藏" else "显示")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = allowSelfSigned,
                        onCheckedChange = { allowSelfSigned = it },
                    )
                    Text(
                        text = "允许自签证书（wss:// 自签 TLS）",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (allowSelfSigned) {
                    Text(
                        text = "用于 SakuraFrp 樱花的 TCP 隧道或自己电脑的自签 wss。开启后会跳过证书链校验，只应填写自己电脑的地址。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                error?.let {
                    Text(
                        text = it,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(
                    text = "token 在电脑的 DSH 设置 → FishChat 里查看。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val cleanName = name.trim()
                val cleanAddress = address.trim()
                val cleanToken = token.trim()
                if (cleanName.isEmpty() || cleanAddress.isEmpty() || cleanToken.isEmpty()) {
                    error = "名称、地址和 token 都要填"
                } else {
                    onSave(
                        Contact(
                            id = existing?.id ?: UUID.randomUUID().toString(),
                            name = cleanName,
                            address = cleanAddress,
                            token = cleanToken,
                            allowSelfSigned = allowSelfSigned,
                        )
                    )
                }
            }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(contact: Contact, onBack: () -> Unit) {
    val session = ChatManager.session(contact.id)
    if (session == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    BackHandler { onBack() }
    val messages by session.messages.collectAsStateWithLifecycle()
    val connection by session.connection.collectAsStateWithLifecycle()
    val generating by session.generating.collectAsStateWithLifecycle()
    val error by session.lastError.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf("") }
    var inputFocused by remember { mutableStateOf(false) }
    var initialScrollDone by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val prepared = withContext(Dispatchers.IO) {
                    try {
                        prepareImageForUpload(context, uri)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (prepared == null) {
                    snackbar.showSnackbar("图片太大、读取失败或格式不支持")
                } else if (!session.sendImage(prepared.bytes, prepared.mimeType, prepared.fileName)) {
                    snackbar.showSnackbar("图片太大，发送失败")
                }
            }
        }
    }

    // Only a chat that is actually on screen and in the foreground counts as
    // read; messages that arrive while the app is in the background correctly
    // raise the unread badge.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> ChatManager.openChat(contact.id)
                Lifecycle.Event.ON_PAUSE -> {
                    if (ChatManager.isChatActive(contact.id)) ChatManager.openChat(null)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            ChatManager.openChat(contact.id)
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (ChatManager.isChatActive(contact.id)) ChatManager.openChat(null)
        }
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            if (!initialScrollDone) {
                // Opening a long chat should land on the latest message at once,
                // not play a long scroll animation from the top.
                listState.scrollToItem(messages.lastIndex)
                initialScrollDone = true
            } else {
                listState.animateScrollToItem(messages.lastIndex)
            }
        }
    }
    // The list keeps its scroll anchor when the keyboard shrinks the viewport;
    // when the visible height changes (including the whole IME animation),
    // bring the newest message back above the input.
    LaunchedEffect(inputFocused, messages.size) {
        if (!inputFocused || messages.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.viewportEndOffset }
            .collectLatest {
                delay(120)
                listState.animateScrollToItem(messages.lastIndex)
            }
    }
    LaunchedEffect(error) {
        val text = error
        if (text != null) {
            snackbar.showSnackbar(text)
            session.clearError()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Column {
                        Text(
                            text = contact.name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = chatStatusLabel(connection, generating),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (connection == ConnectionState.AUTH_FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            if (connection == ConnectionState.AUTH_FAILED) {
                Surface(color = MaterialTheme.colorScheme.errorContainer) {
                    Text(
                        text = "认证失败：请返回联系人列表，编辑地址或 token。",
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            if (messages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("🐟", fontSize = 48.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = if (connection == ConnectionState.CONNECTED) "打个招呼吧" else "正在连接…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(messages, key = { it.id }) { message ->
                        MessageBubble(message = message, onRetry = { session.retryMessage(message.id) })
                    }
                }
            }

            if (generating) {
                Text(
                    text = "正在回复…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text("说点什么…") },
                        maxLines = 4,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { inputFocused = it.isFocused },
                        leadingIcon = {
                            IconButton(onClick = {
                                imagePicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            }) {
                                Icon(Icons.Default.Add, contentDescription = "发送图片或表情包")
                            }
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            val text = input
                            input = ""
                            session.sendText(text)
                        },
                        enabled = input.isNotBlank(),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(
                                if (input.isNotBlank()) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Send,
                            contentDescription = "发送",
                            tint = if (input.isNotBlank()) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage, onRetry: () -> Unit) {
    val isUser = message.role == "user"
    val bubbleColor = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val shape = if (isUser) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 18.dp)
    }
    val failed = isUser && message.status == MessageStatus.FAILED
    val sending = isUser && message.status == MessageStatus.SENDING

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Surface(
            color = bubbleColor,
            contentColor = contentColor,
            shape = shape,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(shape)
                .clickable(enabled = failed, onClick = onRetry),
        ) {
            if (message.kind == "image") {
                ImageMessageContent(message)
            } else {
                Text(
                    text = message.text.ifBlank { if (message.kind == "image") "[图片]" else "" },
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        val meta = buildString {
            append(formatClock(message.ts))
            if (sending) append(" · 发送中…")
            if (failed) append(" · 发送失败，点按重试")
        }
        Text(
            text = meta,
            style = MaterialTheme.typography.labelSmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun ImageMessageContent(message: ChatMessage) {
    val base64 = message.imageBase64
    if (base64.isNullOrBlank()) {
        ImageCaptionText(message)
        return
    }
    val context = LocalContext.current
    val drawable by produceState<Drawable?>(initialValue = null, key1 = base64) {
        value = withContext(Dispatchers.IO) { decodeDrawableBase64(context, base64) }
    }
    val current = drawable
    if (current == null) {
        ImageCaptionText(message)
        return
    }
    DisposableEffect(current) {
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) stopAnimated(current)
        }
    }
    Column {
        AndroidView(
            factory = { viewContext ->
                ImageView(viewContext).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    adjustViewBounds = true
                    setContentDescription(message.text.ifBlank { "图片" })
                }
            },
            update = { view ->
                if (view.drawable !== current) view.setImageDrawable(current)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) startAnimatedIfNeeded(current)
            },
            modifier = Modifier
                .widthIn(max = 240.dp)
                .heightIn(max = 320.dp),
        )
        if (!message.caption.isNullOrBlank()) {
            Text(
                text = message.caption,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun ImageCaptionText(message: ChatMessage) {
    Column {
        Text(
            text = message.text.ifBlank { "[图片]" },
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
        if (!message.caption.isNullOrBlank()) {
            Text(
                text = message.caption,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

private fun connectionLabel(state: ConnectionState, generating: Boolean): String = when (state) {
    ConnectionState.CONNECTED -> if (generating) "回复中…" else "在线"
    ConnectionState.CONNECTING, ConnectionState.AUTHENTICATING -> "连接中…"
    ConnectionState.RECONNECTING -> "重连中…"
    ConnectionState.AUTH_FAILED -> "认证失败"
    ConnectionState.DISCONNECTED -> "离线"
}

private fun chatStatusLabel(state: ConnectionState, generating: Boolean): String = when (state) {
    ConnectionState.CONNECTED -> if (generating) "正在回复…" else "在线"
    ConnectionState.CONNECTING, ConnectionState.AUTHENTICATING -> "连接中…"
    ConnectionState.RECONNECTING -> "重连中… 消息会自动补发"
    ConnectionState.AUTH_FAILED -> "认证失败"
    ConnectionState.DISCONNECTED -> "离线"
}

private fun connectionColor(state: ConnectionState): Color = when (state) {
    ConnectionState.CONNECTED -> Color(0xFF22C55E)
    ConnectionState.CONNECTING, ConnectionState.AUTHENTICATING, ConnectionState.RECONNECTING -> Color(0xFFF59E0B)
    ConnectionState.AUTH_FAILED -> Color(0xFFE5484D)
    ConnectionState.DISCONNECTED -> Color(0xFF9CA3AF)
}

private fun formatClock(ts: Long): String {
    val zone = ZoneId.systemDefault()
    val dateTime = Instant.ofEpochMilli(ts).atZone(zone)
    return if (dateTime.toLocalDate() == LocalDate.now(zone)) {
        dateTime.format(DateTimeFormatter.ofPattern("HH:mm"))
    } else {
        dateTime.format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
    }
}

private fun decodeDrawableBase64(context: Context, base64: String): Drawable? {
    return try {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeAnimatedDrawable(bytes)
        } else {
            decodeBitmapDrawable(context, bytes)
        }
    } catch (_: Exception) {
        null
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private fun decodeAnimatedDrawable(bytes: ByteArray): Drawable? {
    return try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer.wrap(bytes)))
    } catch (_: Exception) {
        null
    }
}

private fun decodeBitmapDrawable(context: Context, bytes: ByteArray): Drawable? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > 1200 || bounds.outHeight / sample > 1200) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        BitmapDrawable(context.resources, bitmap)
    } catch (_: Exception) {
        null
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private fun startAnimatedIfNeeded(drawable: Drawable) {
    if (drawable is AnimatedImageDrawable) {
        drawable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        if (!drawable.isRunning) {
            try {
                drawable.start()
            } catch (_: Exception) {
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.P)
private fun stopAnimated(drawable: Drawable) {
    if (drawable is AnimatedImageDrawable) {
        try {
            drawable.stop()
        } catch (_: Exception) {
        }
    }
}
