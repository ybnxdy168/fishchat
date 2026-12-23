package com.fishchat.app

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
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
import android.widget.Toast
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
fun ContactsScreen(
    onOpenChat: (String) -> Unit,
    onOpenDiary: () -> Unit = {},
) {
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
                    Box {
                        IconButton(onClick = { showScanMenu = true }) {
                            Icon(Icons.Default.Add, contentDescription = "添加")
                        }
                        DropdownMenu(
                            expanded = showScanMenu,
                            onDismissRequest = { showScanMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("扫码添加新的鱼") },
                                onClick = {
                                    showScanMenu = false
                                    startCameraScan()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("从相册选二维码图片") },
                                onClick = {
                                    showScanMenu = false
                                    qrImagePicker.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                    )
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(if (updateBusy) "正在检查更新…" else "检查更新") },
                                enabled = !updateBusy,
                                onClick = {
                                    showScanMenu = false
                                    checkForUpdates()
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = true,
                    onClick = {},
                    icon = { Icon(Icons.Default.Home, contentDescription = "聊天") },
                    label = { Text("聊天") },
                )
                NavigationBarItem(
                    selected = false,
                    onClick = onOpenDiary,
                    icon = { Icon(Icons.Default.DateRange, contentDescription = "日记") },
                    label = { Text("日记") },
                )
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
                "点右上角的 +，扫码添加电脑上的小肥鱼。\n电脑开着 DSH，手机就能找到它。",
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
    var name by rememberSaveable { mutableStateOf(existing?.name ?: "小肥鱼") }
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
                    placeholder = { Text("小肥鱼 / 大肥鱼") },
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
    val messages by session.messages.collectAsStateWithLifecycle()
    val connection by session.connection.collectAsStateWithLifecycle()
    val generating by session.generating.collectAsStateWithLifecycle()
    val error by session.lastError.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    var input by rememberSaveable { mutableStateOf(ChatManager.loadDraft(contact.id)) }
    var inputFocused by remember { mutableStateOf(false) }
    var initialScrollDone by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var searchRunning by remember { mutableStateOf(false) }
    var highlightId by remember { mutableStateOf<String?>(null) }
    var viewerMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingJump by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingImages by remember { mutableStateOf<List<PreparedImage>>(emptyList()) }
    var pendingCaption by remember { mutableStateOf("") }
    var preparingImages by remember { mutableStateOf(false) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<PendingFile?>(null) }
    var pendingFileCaption by remember { mutableStateOf("") }
    var preparingFile by remember { mutableStateOf(false) }
    BackHandler {
        if (searchOpen) {
            searchOpen = false
            searchQuery = ""
            searchResults = emptyList()
        } else {
            onBack()
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(9)) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                preparingImages = true
                val prepared = withContext(Dispatchers.IO) {
                    uris.mapNotNull { uri ->
                        try {
                            prepareImageForUpload(context, uri)
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
                preparingImages = false
                if (prepared.isEmpty()) {
                    snackbar.showSnackbar("图片太大、读取失败或格式不支持")
                } else {
                    if (prepared.size < uris.size) {
                        snackbar.showSnackbar("有 ${uris.size - prepared.size} 张图片读取失败，已跳过")
                    }
                    pendingImages = prepared
                    pendingCaption = ""
                }
            }
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                preparingFile = true
                val picked = withContext(Dispatchers.IO) {
                    try {
                        readPickedFile(context, uri)
                    } catch (_: Exception) {
                        null
                    }
                }
                preparingFile = false
                if (picked == null) {
                    snackbar.showSnackbar("文件读取失败或超过 ${MAX_FILE_BYTES / (1024 * 1024)}MB")
                } else {
                    pendingFile = picked
                    pendingFileCaption = ""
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
    // Search runs on IO against the whole locally saved history (plus the live
    // session), debounced so typing does not re-parse prefs on every key.
    LaunchedEffect(searchOpen, searchQuery, messages.size) {
        if (!searchOpen || searchQuery.isBlank()) {
            searchResults = emptyList()
            searchRunning = false
            return@LaunchedEffect
        }
        searchRunning = true
        delay(200)
        val found = withContext(Dispatchers.IO) {
            ChatManager.searchMessages(contact.id, searchQuery)
        }
        searchResults = found
        searchRunning = false
    }
    LaunchedEffect(highlightId) {
        val id = highlightId ?: return@LaunchedEffect
        delay(3000)
        if (highlightId == id) highlightId = null
    }
    // A search result tap closes the search and lands on that message; the
    // bubble gets a temporary highlight border so it is easy to spot.
    LaunchedEffect(pendingJump, searchOpen) {
        val target = pendingJump ?: return@LaunchedEffect
        if (searchOpen) return@LaunchedEffect
        val list = session.messages.value
        val index = list.indexOfFirst {
            it.id == target.id ||
                (target.clientMsgId != null && it.clientMsgId == target.clientMsgId) ||
                (target.seq != null && it.seq == target.seq)
        }
        pendingJump = null
        if (index >= 0) {
            listState.scrollToItem(index)
            highlightId = list[index].id
        } else {
            snackbar.showSnackbar("这条消息不在当前会话记录里")
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = {
                        if (searchOpen) {
                            searchOpen = false
                            searchQuery = ""
                            searchResults = emptyList()
                        } else {
                            onBack()
                        }
                    }) {
                        Icon(
                            imageVector = if (searchOpen) Icons.Default.Close else Icons.Default.ArrowBack,
                            contentDescription = if (searchOpen) "关闭搜索" else "返回",
                        )
                    }
                },
                title = {
                    if (searchOpen) {
                        Text(
                            text = "搜索聊天记录",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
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
                    }
                },
                actions = {
                    if (!searchOpen) {
                        IconButton(onClick = { searchOpen = true }) {
                            Icon(Icons.Default.Search, contentDescription = "搜索聊天记录")
                        }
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

            if (searchOpen) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("搜索当前会话的消息") },
                        singleLine = true,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "清空")
                                }
                            }
                        },
                    )
                    when {
                        searchQuery.isBlank() -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "输入关键词，搜索这个会话里保存的消息",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        searchRunning && searchResults.isEmpty() -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "正在搜索…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        searchResults.isEmpty() -> Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "没有找到包含“${searchQuery.trim()}”的消息",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> {
                            Text(
                                text = "找到 ${searchResults.size} 条",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                            )
                            LazyColumn(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(searchResults, key = { "search-${it.id}" }) { message ->
                                    SearchResultRow(
                                        message = message,
                                        query = searchQuery,
                                        onClick = {
                                            searchOpen = false
                                            searchQuery = ""
                                            searchResults = emptyList()
                                            pendingJump = message
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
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
                            MessageBubble(
                                message = message,
                                highlighted = highlightId == message.id,
                                onRetry = { session.retryMessage(message.id) },
                                onImageClick = { viewerMessage = message },
                            )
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
                            onValueChange = {
                                input = it
                                ChatManager.saveDraft(contact.id, it)
                            },
                            placeholder = { Text("说点什么…") },
                            maxLines = 4,
                            shape = RoundedCornerShape(22.dp),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { inputFocused = it.isFocused },
                            leadingIcon = {
                                Box {
                                    IconButton(
                                        onClick = { attachMenuOpen = true },
                                        enabled = !preparingImages && !preparingFile,
                                    ) {
                                        if (preparingImages || preparingFile) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Icon(Icons.Default.Add, contentDescription = "添加附件")
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = attachMenuOpen,
                                        onDismissRequest = { attachMenuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("图片") },
                                            onClick = {
                                                attachMenuOpen = false
                                                imagePicker.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                )
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("文件") },
                                            onClick = {
                                                attachMenuOpen = false
                                                filePicker.launch(arrayOf("*/*"))
                                            },
                                        )
                                    }
                                }
                            },
                        )
                        Spacer(Modifier.width(8.dp))
                        IconButton(
                            onClick = {
                                val text = input
                                input = ""
                                ChatManager.saveDraft(contact.id, "")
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

    if (pendingImages.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = {
                pendingImages = emptyList()
                pendingCaption = ""
            },
            title = { Text("发送 ${pendingImages.size} 张图片") },
            text = {
                Column {
                    Text(
                        text = "每张图片会单独发成一条图片消息，说明文字跟着第一张一起发。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pendingCaption,
                        onValueChange = { pendingCaption = it.take(MAX_CAPTION_CHARS) },
                        placeholder = { Text("加一句说明（可选）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("${pendingCaption.length}/$MAX_CAPTION_CHARS") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val images = pendingImages
                    val caption = pendingCaption
                    pendingImages = emptyList()
                    pendingCaption = ""
                    val sent = session.sendImages(images, caption)
                    if (sent <= 0) {
                        scope.launch { snackbar.showSnackbar("图片太大，发送失败") }
                    }
                }) { Text("发送") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingImages = emptyList()
                    pendingCaption = ""
                }) { Text("取消") }
            },
        )
    }

    pendingFile?.let { file ->
        AlertDialog(
            onDismissRequest = {
                pendingFile = null
                pendingFileCaption = ""
            },
            title = { Text("发送文件") },
            text = {
                Column {
                    Text(
                        text = file.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatFileSize(file.bytes.size.toLong()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pendingFileCaption,
                        onValueChange = { pendingFileCaption = it.take(MAX_CAPTION_CHARS) },
                        placeholder = { Text("加一句说明（可选）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("${pendingFileCaption.length}/$MAX_CAPTION_CHARS") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val picked = file
                    val caption = pendingFileCaption
                    pendingFile = null
                    pendingFileCaption = ""
                    val ok = session.sendFile(picked.bytes, picked.mime, picked.name, caption)
                    if (!ok) {
                        scope.launch { snackbar.showSnackbar("文件发送失败") }
                    }
                }) { Text("发送") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingFile = null
                    pendingFileCaption = ""
                }) { Text("取消") }
            },
        )
    }

    viewerMessage?.let { message ->
        ImageViewerDialog(message = message, onDismiss = { viewerMessage = null })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessage,
    highlighted: Boolean = false,
    onRetry: () -> Unit,
    onImageClick: () -> Unit = {},
) {
    val isUser = message.role == "user"
    val context = LocalContext.current
    val bubbleColor = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val shape = if (isUser) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 6.dp, bottomEnd = 18.dp)
    }
    val failed = isUser && message.status == MessageStatus.FAILED
    val sending = isUser && message.status == MessageStatus.SENDING
    // 仅助手消息可复制：文字消息复制正文，图片复制 caption，文件复制文件名。
    val copyText = if (isUser) {
        null
    } else {
        when (message.kind) {
            "image" -> message.caption
            "file" -> message.fileName ?: message.caption
            else -> message.text
        }?.takeIf { it.isNotBlank() }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Surface(
            color = bubbleColor,
            contentColor = contentColor,
            shape = shape,
            border = if (highlighted) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .clip(shape)
                .combinedClickable(
                    enabled = failed || copyText != null,
                    onClickLabel = if (failed) "重试发送" else null,
                    onLongClickLabel = if (copyText != null) "复制" else null,
                    onClick = { if (failed) onRetry() },
                    onLongClick = {
                        if (copyText != null) copyTextToClipboard(context, copyText)
                    },
                ),
        ) {
            if (message.kind == "image") {
                ImageMessageContent(message, onImageClick)
            } else if (message.kind == "file") {
                FileMessageContent(message)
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
private fun ImageMessageContent(message: ChatMessage, onImageClick: () -> Unit) {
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
                .heightIn(max = 320.dp)
                .clickable(onClick = onImageClick),
        )
        // The computer side stores a phone caption in the image message's
        // text; older/local data may carry it in caption instead. Show either,
        // once.
        val caption = message.caption?.takeIf { it.isNotBlank() }
            ?: message.text.takeIf { it.isNotBlank() && it != "[图片]" }
        if (!caption.isNullOrBlank()) {
            Text(
                text = caption,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun FileMessageContent(message: ChatMessage) {
    val context = LocalContext.current
    val hasData = !message.imageBase64.isNullOrBlank()
    val name = message.fileName ?: message.text.ifBlank { "文件" }
    val sizeText = if (hasData) {
        val decodedLength = (message.imageBase64!!.length * 3L) / 4L
        formatFileSize(decodedLength)
    } else {
        "文件内容已清理"
    }
    Row(
        modifier = Modifier
            .clickable(enabled = hasData) {
                val error = openFileMessage(context, message)
                if (error != null) Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
            }
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("📄", fontSize = 26.sp)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.widthIn(max = 220.dp)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = sizeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (!message.caption.isNullOrBlank()) {
        Text(
            text = message.caption,
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

private data class PendingFile(
    val name: String,
    val mime: String,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        other is PendingFile && name == other.name && mime == other.mime && bytes.contentEquals(other.bytes)

    override fun hashCode(): Int = 31 * (31 * name.hashCode() + mime.hashCode()) + bytes.contentHashCode()
}

private fun readPickedFile(context: Context, uri: Uri): PendingFile? {
    var name: String? = null
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) name = cursor.getString(index)
            }
        }
    } catch (_: Exception) {
    }
    val resolver = context.contentResolver
    val bytes = resolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_FILE_BYTES) return@use null
            out.write(buffer, 0, read)
        }
        out.toByteArray()
    } ?: return null
    if (bytes.isEmpty()) return null
    val mime = resolver.getType(uri)?.takeIf { it.isNotBlank() }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(
            (name ?: "").substringAfterLast('.', "").lowercase()
        )
        ?: "application/octet-stream"
    val safeName = (name ?: "file").substringAfterLast('/').substringAfterLast('\\').take(120).ifBlank { "file" }
    return PendingFile(safeName, mime, bytes)
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun openFileMessage(context: Context, message: ChatMessage): String? {
    val data = message.imageBase64 ?: return "文件内容已清理，可以让对方重发"
    val bytes = try {
        Base64.decode(data, Base64.DEFAULT)
    } catch (_: Exception) {
        return "文件数据损坏"
    }
    if (bytes.isEmpty()) return "文件数据损坏"
    val rawName = (message.fileName ?: message.text).ifBlank { "file" }
    val safeName = rawName.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").take(120).ifBlank { "file" }
    return try {
        val dir = File(context.cacheDir, "files").apply { mkdirs() }
        val file = File(dir, safeName)
        file.writeBytes(bytes)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, message.mediaType ?: "application/octet-stream")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            null
        } catch (_: ActivityNotFoundException) {
            "没有能打开这类文件的应用，可先保存到文件管理"
        }
    } catch (e: Exception) {
        "打开失败：${e.message ?: "未知错误"}"
    }
}

@Composable
private fun ImageViewerDialog(message: ChatMessage, onDismiss: () -> Unit) {
    val base64 = message.imageBase64 ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawable by produceState<Drawable?>(initialValue = null, key1 = base64) {
        value = withContext(Dispatchers.IO) { decodeDrawableBase64(context, base64) }
    }
    val current = drawable
    DisposableEffect(current) {
        onDispose {
            if (current != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) stopAnimated(current)
        }
    }
    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var saving by remember { mutableStateOf(false) }
    val saveNow: () -> Unit = {
        if (!saving) {
            saving = true
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    saveImageBase64ToGallery(context, base64, message.fileName, message.mediaType)
                }
                saving = false
                val text = result.fold(
                    onSuccess = { "已保存到相册：$it" },
                    onFailure = { "保存失败：${it.message ?: "未知错误"}" },
                )
                Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            saveNow()
        } else {
            Toast.makeText(context, "没有存储权限，保存不了", Toast.LENGTH_SHORT).show()
        }
    }
    val requestSave: () -> Unit = {
        val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            permissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            saveNow()
        }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                if (current != null) {
                    AndroidView(
                        factory = { viewContext ->
                            ImageView(viewContext).apply {
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                )
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setContentDescription(message.text.ifBlank { "图片" })
                            }
                        },
                        update = { view ->
                            if (view.drawable !== current) view.setImageDrawable(current)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) startAnimatedIfNeeded(current)
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                } else {
                    CircularProgressIndicator(color = Color.White)
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val next = (scale * zoom).coerceIn(1f, 5f)
                            scale = next
                            offset = if (next > 1f) offset + pan else Offset.Zero
                        }
                    },
            )
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = requestSave, enabled = !saving) {
                    Text(if (saving) "保存中…" else "保存", color = Color.White)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color.White)
                }
            }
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
        if (!message.caption.isNullOrBlank() && message.caption != message.text) {
            Text(
                text = message.caption,
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun SearchResultRow(message: ChatMessage, query: String, onClick: () -> Unit) {
    val highlightColor = MaterialTheme.colorScheme.primary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (message.role == "user") "我" else "对方",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = formatClock(message.ts),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (message.kind == "image" || message.kind == "file") {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (message.kind == "image") "图片" else "文件",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = highlightKeyword(searchSnippet(message, query), query, highlightColor),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun searchSnippet(message: ChatMessage, query: String, maxLength: Int = 100): String {
    val candidates = buildList {
        if (message.text.isNotBlank() && message.text != "[图片]") add(message.text)
        message.caption?.takeIf { it.isNotBlank() }?.let { add(it) }
        message.fileName?.takeIf { it.isNotBlank() }?.let { add(it) }
        if (message.kind == "image") add("[图片]")
        if (message.kind == "file") add("[文件]")
    }
    val raw = candidates.firstOrNull { it.contains(query, ignoreCase = true) }
        ?: candidates.firstOrNull()
        ?: message.text
    val source = raw.replace(Regex("\\s+"), " ").trim()
    if (source.length <= maxLength) return source
    val hit = source.indexOf(query, ignoreCase = true).let { if (it < 0) 0 else it }
    val start = (hit - maxLength / 3).coerceIn(0, (source.length - maxLength).coerceAtLeast(0))
    val end = (start + maxLength).coerceAtMost(source.length)
    return (if (start > 0) "…" else "") + source.substring(start, end) + (if (end < source.length) "…" else "")
}

private fun highlightKeyword(source: String, query: String, color: Color): AnnotatedString {
    val needle = query.trim()
    if (needle.isEmpty()) return AnnotatedString(source)
    return buildAnnotatedString {
        var index = 0
        while (index < source.length) {
            val hit = source.indexOf(needle, index, ignoreCase = true)
            if (hit < 0) {
                append(source.substring(index))
                break
            }
            if (hit > index) append(source.substring(index, hit))
            withStyle(
                SpanStyle(
                    color = color,
                    fontWeight = FontWeight.Bold,
                    background = color.copy(alpha = 0.16f),
                )
            ) {
                append(source.substring(hit, hit + needle.length))
            }
            index = hit + needle.length
        }
    }
}

private fun connectionLabel(state: ConnectionState, generating: Boolean): String =
    if (state == ConnectionState.CONNECTED) "在线" else "不在线"

private fun chatStatusLabel(state: ConnectionState, generating: Boolean): String =
    if (state == ConnectionState.CONNECTED) "在线" else "不在线"

private fun connectionColor(state: ConnectionState): Color =
    if (state == ConnectionState.CONNECTED) Color(0xFF22C55E) else Color(0xFF9CA3AF)

private fun copyTextToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("FishChat 消息", text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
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
