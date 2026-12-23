package com.fishchat.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryScreen(onBack: () -> Unit) {
    val contacts by ChatManager.contacts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var requesting by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<DiaryEntry>>(emptyList()) }
    var today by remember { mutableStateOf(LocalDate.now().toString()) }
    var writtenToday by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickWriter by remember { mutableStateOf(false) }
    var confirmAgain by remember { mutableStateOf(false) }

    suspend fun fetchAll() {
        val list = contacts
        if (list.isEmpty()) {
            entries = emptyList()
            error = null
            return
        }
        val results = withContext(Dispatchers.IO) {
            list.map { contact -> contact to DiaryClient.fetch(contact) }
        }
        val merged = LinkedHashMap<String, DiaryEntry>()
        var written = false
        var day = today
        var firstError: String? = null
        for ((contact, snap) in results) {
            if (snap.message.isNotBlank()) {
                if (firstError == null) firstError = snap.message
                continue
            }
            if (snap.today.isNotBlank()) day = snap.today
            if (snap.writtenToday) written = true
            for (entry in snap.entries) {
                val key = "${entry.date}|${entry.heading}|${entry.content}"
                if (!merged.containsKey(key)) {
                    merged[key] = entry.copy(author = entry.author.ifBlank { contact.name })
                }
            }
        }
        entries = merged.values.sortedWith(
            compareByDescending<DiaryEntry> { it.date }.thenByDescending { it.id }
        )
        today = day
        writtenToday = written
        error = if (merged.isEmpty() && firstError != null) firstError else null
    }

    fun startWrite(contact: Contact) {
        scope.launch {
            requesting = true
            val failure = withContext(Dispatchers.IO) { DiaryClient.requestNew(contact) }
            if (failure != null) {
                requesting = false
                snackbar.showSnackbar(failure)
                return@launch
            }
            snackbar.showSnackbar("已经叫${contact.name}写了，等它写完…")
            val before = entries.map { "${it.id}|${it.content}" }
            var tries = 0
            while (tries < 48) {
                delay(2500)
                tries += 1
                fetchAll()
                val after = entries.map { "${it.id}|${it.content}" }
                if (after != before || (writtenToday && entries.isNotEmpty())) {
                    if (after != before) break
                }
            }
            requesting = false
        }
    }

    LaunchedEffect(Unit) {
        fetchAll()
        loading = false
    }
    BackHandler(onBack = onBack)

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
                title = { Text("日记", fontWeight = FontWeight.SemiBold) },
                actions = {
                    TextButton(
                        onClick = {
                            if (refreshing) return@TextButton
                            refreshing = true
                            scope.launch {
                                fetchAll()
                                refreshing = false
                            }
                        },
                        enabled = !requesting,
                    ) {
                        if (refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("刷新")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (writtenToday) "今天（$today）已经写过了" else "今天（$today）还没写",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "日记是共享的：小肥鱼和大肥鱼都写在同一本里，手机上看到的也是同一份。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                when {
                                    contacts.isEmpty() -> scope.launch { snackbar.showSnackbar("还没有联系人，先在首页添加电脑") }
                                    requesting -> Unit
                                    writtenToday -> confirmAgain = true
                                    contacts.size == 1 -> startWrite(contacts[0])
                                    else -> pickWriter = true
                                }
                            },
                            enabled = !requesting,
                        ) {
                            if (requesting) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.size(6.dp))
                                Text("等它写…")
                            } else {
                                Text("写一篇新的")
                            }
                        }
                    }
                }
            }

            error?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (loading) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (entries.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (contacts.isEmpty()) "先添加一台电脑，日记才会出现在这里" else "还没有日记",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                val pagerState = rememberPagerState(pageCount = { entries.size })
                LaunchedEffect(entries.size) {
                    if (entries.isNotEmpty() && pagerState.currentPage >= entries.size) {
                        pagerState.scrollToPage(0)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) {
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(1.dp)
                                    .background(MaterialTheme.colorScheme.outlineVariant),
                            )
                        }
                        val selected = pagerState.currentPage == index
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { scope.launch { pagerState.animateScrollToPage(index) } }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (selected) 10.dp else 7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.outlineVariant
                                    ),
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = entry.date.takeLast(5),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    pageSpacing = 18.dp,
                    contentPadding = PaddingValues(horizontal = 28.dp, vertical = 8.dp),
                ) { page ->
                    val entry = entries.getOrNull(page) ?: return@HorizontalPager
                    val offset = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFFFFFDF4),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationY = offset * 28f
                                cameraDistance = 12f * density
                                alpha = 1f - (abs(offset).coerceIn(0f, 1f) * 0.3f)
                            },
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                        ) {
                            Text(
                                text = entry.date,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFF3A332A),
                            )
                            if (entry.heading.isNotBlank()) {
                                Text(
                                    text = entry.heading,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color(0xFF8A7A5C),
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(Color(0xFFD8CDB8)),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = entry.content.ifBlank { "（这篇只有标题）" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color(0xFF3A332A),
                                lineHeight = 24.sp,
                            )
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = "—— ${entry.author}",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8A7A5C),
                                modifier = Modifier.align(Alignment.End),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "第 ${page + 1} / ${entries.size} 篇 · 左右翻页",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFB0A58F),
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmAgain) {
        AlertDialog(
            onDismissRequest = { confirmAgain = false },
            title = { Text("今天已经写过了") },
            text = { Text("今天（$today）已经有一篇日记了，还要再写一篇吗？") },
            confirmButton = {
                TextButton(onClick = {
                    confirmAgain = false
                    if (contacts.size == 1) startWrite(contacts[0]) else if (contacts.size > 1) pickWriter = true
                }) { Text("再写一篇") }
            },
            dismissButton = {
                TextButton(onClick = { confirmAgain = false }) { Text("算了") }
            },
        )
    }

    if (pickWriter) {
        AlertDialog(
            onDismissRequest = { pickWriter = false },
            title = { Text("让谁来写") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (contact in contacts) {
                        TextButton(
                            onClick = {
                                pickWriter = false
                                startWrite(contact)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(contact.name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { pickWriter = false }) { Text("取消") }
            },
        )
    }
}
