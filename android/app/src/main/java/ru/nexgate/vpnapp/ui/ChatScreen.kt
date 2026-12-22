package ru.nexgate.vpnapp.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.data.ChatJson
import ru.nexgate.vpnapp.data.ChatNotifier
import ru.nexgate.vpnapp.data.ChatPresence
import ru.nexgate.vpnapp.data.ChatMember
import ru.nexgate.vpnapp.data.ChatMessage
import ru.nexgate.vpnapp.data.ChatOkResult
import ru.nexgate.vpnapp.data.ChatPageResult
import ru.nexgate.vpnapp.data.ChatReply
import ru.nexgate.vpnapp.data.ChatMessageResult
import ru.nexgate.vpnapp.data.VpnProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

private const val CHAT_POLL_MS = 2_500L
private const val GROUP_GAP_MS = 120_000L

private val QuickReactions = listOf("❤️", "👍", "😂", "😮", "😢", "🔥", "🎉", "🙏")

private val EmojiTray = listOf(
    "😀", "😄", "😂", "🤣", "😊", "😍", "😘", "😎", "🤔", "😴", "😢", "😭", "😮", "😡", "🥳", "😇",
    "👍", "👎", "👏", "🙏", "💪", "👋", "❤️", "💔", "🔥", "🎉", "🎂", "🌹", "☀️", "🌙", "⭐", "✅",
    "🚗", "🏠", "📷", "☕", "🍕", "🐱", "🐶", "🌸", "🇷🇺", "👨‍👩‍👧‍👦", "💯", "🤝", "🫶", "👌", "🤞",
)

private val RuLocale: Locale = Locale.forLanguageTag("ru")
private val Zone: ZoneId = ZoneId.systemDefault()
private val TimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm").withZone(Zone)
private val DateFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", RuLocale)

// ---------------- Чистая логика списка (покрыта юнит-тестами) ----------------

/** Сообщение, принятое у пользователя офлайн и ещё не отправленное (очередь повторной отправки). */
private data class PendingChat(
    val id: Long,
    val text: String,
    val replyId: Long? = null,
    val replyAuthor: String? = null,
    val replyText: String? = null,
)

internal sealed interface ChatDisplayItem {
    data class DateHeader(val dayStartMs: Long) : ChatDisplayItem
    data class Msg(
        val message: ChatMessage,
        val firstInGroup: Boolean,
        val lastInGroup: Boolean,
    ) : ChatDisplayItem
}

/** Слияние страниц/опросов: новее по id побеждает (правки и удаления приходят так же). */
internal fun mergeChatMessages(
    existing: List<ChatMessage>,
    incoming: List<ChatMessage>,
): List<ChatMessage> =
    (existing + incoming).associateBy { it.id }.values.sortedBy { it.id }

internal fun chatDayStartMs(epochMs: Long): Long {
    if (epochMs <= 0L) return 0L
    return Instant.ofEpochMilli(epochMs).atZone(Zone).toLocalDate()
        .atStartOfDay(Zone).toInstant().toEpochMilli()
}

private fun sameGroup(prev: ChatMessage?, cur: ChatMessage?): Boolean {
    if (prev == null || cur == null || prev.isDeleted || cur.isDeleted) return false
    if (prev.deviceId != cur.deviceId) return false
    if (chatDayStartMs(prev.createdMs) != chatDayStartMs(cur.createdMs)) return false
    val gap = cur.createdMs - prev.createdMs
    return gap in 0..GROUP_GAP_MS
}

internal fun buildChatDisplayItems(messages: List<ChatMessage>): List<ChatDisplayItem> {
    val out = ArrayList<ChatDisplayItem>(messages.size + 4)
    var lastDay = Long.MIN_VALUE
    messages.forEachIndexed { index, msg ->
        val day = chatDayStartMs(msg.createdMs)
        if (day != lastDay) {
            out.add(ChatDisplayItem.DateHeader(day))
            lastDay = day
        }
        val prev = messages.getOrNull(index - 1)
        val next = messages.getOrNull(index + 1)
        out.add(
            ChatDisplayItem.Msg(
                message = msg,
                firstInGroup = !sameGroup(prev, msg),
                lastInGroup = !sameGroup(msg, next),
            )
        )
    }
    return out
}

internal fun chatTimeLabel(epochMs: Long): String =
    if (epochMs <= 0L) "" else TimeFormat.format(Instant.ofEpochMilli(epochMs))

internal fun chatDateLabel(dayStartMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    if (dayStartMs <= 0L) return ""
    val date = Instant.ofEpochMilli(dayStartMs).atZone(Zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMs).atZone(Zone).toLocalDate()
    return when (date) {
        today -> "Сегодня"
        today.minusDays(1) -> "Вчера"
        else -> DateFormat.format(date).replaceFirstChar { it.uppercase(RuLocale) }
    }
}

internal fun chatInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
    if (parts.isEmpty()) return "?"
    val first = parts[0].firstOrNull()?.uppercaseChar() ?: '?'
    val second = parts.getOrNull(1)?.firstOrNull()?.uppercaseChar()
    return if (second != null) "$first$second" else first.toString()
}

private val AvatarPalette = listOf(
    Color(0xFFE5484D), Color(0xFFFF8A3D), Color(0xFF8E5BD6), Color(0xFF2FA84F),
    Color(0xFF1CA8C9), Color(0xFF3375E8), Color(0xFFDB4E9B), Color(0xFF12A594),
)

internal fun chatAvatarColor(seed: String): Color =
    AvatarPalette[abs(seed.hashCode()) % AvatarPalette.size]

internal fun pluralRu(count: Int, one: String, few: String, many: String): String {
    val mod10 = count % 10
    val mod100 = count % 100
    return when {
        mod10 == 1 && mod100 != 11 -> one
        mod10 in 2..4 && mod100 !in 12..14 -> few
        else -> many
    }
}

/** Лёгкая разметка в стиле Telegram: **жир**, __жир__, *курсив*, `код`, ~~зачеркнутый~~. */
internal fun chatFormatted(text: String, codeBackground: Color): AnnotatedString {
    val regex = Regex("""(\*\*.+?\*\*|__.+?__|\*[^*\n]+?\*|`[^`\n]+?`|~~.+?~~)""", RegexOption.DOT_MATCHES_ALL)
    return buildAnnotatedString {
        var pos = 0
        for (match in regex.findAll(text)) {
            if (match.range.first > pos) append(text.substring(pos, match.range.first))
            val token = match.value
            when {
                token.startsWith("**") && token.endsWith("**") && token.length > 4 ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(token.drop(2).dropLast(2)) }
                token.startsWith("__") && token.endsWith("__") && token.length > 4 ->
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(token.drop(2).dropLast(2)) }
                token.startsWith("`") && token.endsWith("`") && token.length > 2 ->
                    withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBackground)) {
                        append(token.drop(1).dropLast(1))
                    }
                token.startsWith("~~") && token.endsWith("~~") && token.length > 4 ->
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        append(token.drop(2).dropLast(2))
                    }
                token.startsWith("*") && token.endsWith("*") && token.length > 2 ->
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(token.drop(1).dropLast(1)) }
                else -> append(token)
            }
            pos = match.range.last + 1
        }
        if (pos < text.length) append(text.substring(pos))
    }
}

// ---------------- Экран ----------------

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(graph: AppGraph, profile: VpnProfile?, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val token = graph.store.token.orEmpty()
    val myDeviceId = profile?.device?.id ?: 0L
    val clipboard = LocalClipboardManager.current
    val appContext = LocalContext.current
    val uiPrefs = remember { UiPrefs(appContext) }
    var notifGranted by remember { mutableStateOf(isChatNotificationsGranted(appContext)) }
    var notifAsked by remember { mutableStateOf(uiPrefs.askedNotifications) }
    val notificationPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notifGranted = granted
            uiPrefs.askedNotifications = true
            notifAsked = true
        }

    fun openChatAppDetails() {
        runCatching {
            appContext.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", appContext.packageName, null),
                )
            )
        }
    }

    var messages by remember { mutableStateOf<List<ChatMessage>>(emptyList()) }
    var members by remember { mutableStateOf<List<ChatMember>>(emptyList()) }
    var typingNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var serverNowMs by remember { mutableStateOf(0L) }
    var myLastRead by remember { mutableStateOf(graph.store.chatLastReadId) }
    var loading by remember { mutableStateOf(true) }
    var loadingOlder by remember { mutableStateOf(false) }
    var positioned by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(""))
    }
    var replyTo by remember { mutableStateOf<ChatMessage?>(null) }
    var editingId by remember { mutableStateOf<Long?>(null) }
    var outbox by remember { mutableStateOf<List<PendingChat>>(emptyList()) }
    var sending by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showMembers by remember { mutableStateOf(false) }
    var highlightId by remember { mutableStateOf<Long?>(null) }

    val displayItems = remember(messages) { buildChatDisplayItems(messages) }
    val currentItems by rememberUpdatedState(displayItems)
    var nearBottom by remember { mutableStateOf(true) }

    suspend fun fetchPage(
        afterId: Long = 0L,
        beforeId: Long = 0L,
        updatedAfter: String = "",
        limit: Int = 50,
    ): ChatPageResult = withContext(Dispatchers.IO) {
        graph.api.chatPage(token, afterId = afterId, beforeId = beforeId, updatedAfter = updatedAfter, limit = limit)
    }

    fun applyPage(page: ru.nexgate.vpnapp.data.ChatPage) {
        messages = mergeChatMessages(messages, page.messages)
        members = page.members
        typingNames = page.typing.map { it.name }
        if (page.serverNowMs > 0) serverNowMs = page.serverNowMs
        if (page.myLastReadId > myLastRead) {
            myLastRead = page.myLastReadId
            graph.store.chatLastReadId = myLastRead
        }
        errorText = null
        loading = false
        graph.store.chatCacheJson = ChatJson.messagesToJson(messages)
    }

    fun onUnauthorized() {
        graph.markRevoked("revoked")
    }

    suspend fun loadOlderSuspend(): Boolean {
        val oldest = messages.firstOrNull() ?: return false
        return when (val r = fetchPage(beforeId = oldest.id)) {
            is ChatPageResult.Success -> {
                applyPage(r.page)
                true
            }
            ChatPageResult.Unauthorized -> {
                onUnauthorized()
                false
            }
            is ChatPageResult.Failure -> false
        }
    }

    /** Одна попытка отправки pending-сообщения. Успех — пузырь заменяется серверным. */
    suspend fun dispatchPending(item: PendingChat): Boolean {
        return when (
            val result = withContext(Dispatchers.IO) {
                graph.api.chatSend(token, item.text, item.replyId)
            }
        ) {
            is ChatMessageResult.Success -> {
                messages = mergeChatMessages(messages, listOf(result.message))
                outbox = outbox.filterNot { it.id == item.id }
                errorText = null
                graph.store.chatCacheJson = ChatJson.messagesToJson(messages)
                true
            }
            ChatMessageResult.Unauthorized -> {
                onUnauthorized()
                false
            }
            is ChatMessageResult.Failure -> {
                errorText = result.message
                false
            }
        }
    }

    /** Сеть появилась (успешный опрос) — пробуем отправить голову очереди. */
    suspend fun retryOutbox() {
        val head = outbox.firstOrNull() ?: return
        if (!sending) dispatchPending(head)
    }

    fun react(msg: ChatMessage, emoji: String) {
        scope.launch {
            when (val r = withContext(Dispatchers.IO) { graph.api.chatReaction(token, msg.id, emoji) }) {
                is ChatMessageResult.Success -> messages = mergeChatMessages(messages, listOf(r.message))
                ChatMessageResult.Unauthorized -> onUnauthorized()
                is ChatMessageResult.Failure -> errorText = r.message
            }
        }
    }

    // Пока чат открыт и приложение на экране, push-служба уведомлений не показывает
    // (экран и так живой). Уход в фон (Home) composition не убирает — следим за lifecycle.
    var chatResumed by remember { mutableStateOf(true) }
    val chatLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(chatLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val resumed = event == Lifecycle.Event.ON_RESUME
            ChatPresence.chatOpen = resumed
            chatResumed = resumed
            if (resumed) {
                notifGranted = isChatNotificationsGranted(appContext)
                notifAsked = uiPrefs.askedNotifications
            }
        }
        chatLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            chatLifecycleOwner.lifecycle.removeObserver(observer)
            ChatPresence.chatOpen = false
            chatResumed = false
        }
    }

    // Вход в чат снимает уведомление. Системный запрос разрешения здесь не показываем:
    // сначала объяснение карточкой ниже (один раз), при отказе — баннер со ссылкой в настройки.
    LaunchedEffect(Unit) {
        ChatNotifier.cancel(appContext)
        notifGranted = isChatNotificationsGranted(appContext)
        notifAsked = uiPrefs.askedNotifications
    }

    // Кэш на диске — первое открытие мгновенное, сеть догоняет следом.
    LaunchedEffect(Unit) {
        val cached = graph.store.chatCacheJson?.let { runCatching { ChatJson.parseMessages(it) }.getOrNull() }
        if (!cached.isNullOrEmpty()) {
            messages = mergeChatMessages(messages, cached)
        }
    }

    // Первая загрузка + опрос новых/изменённых каждые 2.5 c, пока экран открыт.
    LaunchedEffect(Unit) {
        when (val r = fetchPage()) {
            is ChatPageResult.Success -> applyPage(r.page)
            ChatPageResult.Unauthorized -> onUnauthorized()
            is ChatPageResult.Failure -> {
                loading = false
                if (messages.isEmpty()) errorText = "Нет связи с сервером. Проверьте интернет и попробуйте ещё раз."
            }
        }
        while (true) {
            delay(CHAT_POLL_MS)
            if (!chatResumed) continue
            val afterId = messages.lastOrNull()?.id ?: 0L
            val updatedAfter = messages.maxOfOrNull { it.updatedAt } ?: ""
            when (val r = fetchPage(afterId = afterId, updatedAfter = updatedAfter)) {
                is ChatPageResult.Success -> {
                    applyPage(r.page)
                    retryOutbox()
                }
                ChatPageResult.Unauthorized -> {
                    onUnauthorized()
                    break
                }
                is ChatPageResult.Failure -> Unit // следующий опрос через 2.5 c
            }
        }
    }

    // «Печатает…»: heartbeat, пока в поле ввода есть текст.
    LaunchedEffect(Unit) {
        while (true) {
            if (chatResumed && input.text.isNotBlank()) {
                withContext(Dispatchers.IO) { graph.api.chatTyping(token) }
            }
            delay(4_000)
        }
    }

    // Открытый чат = всё прочитанное (как в Telegram при входе в группу).
    LaunchedEffect(messages) {
        val latest = messages.lastOrNull()?.id ?: 0L
        if (latest > myLastRead && latest > 0L) {
            val r = withContext(Dispatchers.IO) { graph.api.chatRead(token, latest) }
            if (r is ChatOkResult.Ok) {
                myLastRead = latest
                graph.store.chatLastReadId = latest
                graph.store.chatNotifiedId = latest
                members = members.map { if (it.id == myDeviceId) it.copy(lastReadId = latest) else it }
            } else if (r is ChatOkResult.Unauthorized) {
                onUnauthorized()
            }
        }
    }

    // Удержание у низа: новые сообщения подтягивают ленту, только если пользователь внизу.
    LaunchedEffect(listState) {
        snapshotFlow {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible >= currentItems.lastIndex - 1
        }.collect { nearBottom = it }
    }

    LaunchedEffect(displayItems.size) {
        if (displayItems.isEmpty()) return@LaunchedEffect
        if (!positioned) {
            listState.scrollToItem(displayItems.lastIndex)
            positioned = true
        } else if (nearBottom) {
            listState.animateScrollToItem(displayItems.lastIndex)
        }
    }

    // Подход к началу ленты — подгружаем более старую историю.
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex }.collect { index ->
            if (index <= 1 && !loadingOlder && messages.isNotEmpty() && positioned) {
                loadingOlder = true
                loadOlderSuspend()
                loadingOlder = false
            }
        }
    }

    fun sendCurrent() {
        val text = input.text.trim()
        if (text.isEmpty() || sending) return
        val editId = editingId
        if (editId != null) {
            sending = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { graph.api.chatEdit(token, editId, text) }
                sending = false
                when (result) {
                    is ChatMessageResult.Success -> {
                        messages = mergeChatMessages(messages, listOf(result.message))
                        input = TextFieldValue("")
                        replyTo = null
                        editingId = null
                        errorText = null
                    }
                    ChatMessageResult.Unauthorized -> onUnauthorized()
                    is ChatMessageResult.Failure -> errorText = result.message
                }
            }
            return
        }
        // Новое сообщение: optimistic pending-пузырь + очередь повторной отправки при офлайне.
        val item = PendingChat(
            id = System.currentTimeMillis() * 1000 + (System.nanoTime() and 0x3FFL),
            text = text,
            replyId = replyTo?.id,
            replyAuthor = replyTo?.authorName,
            replyText = replyTo?.let { replyPreviewText(it) },
        )
        outbox = outbox + item
        input = TextFieldValue("")
        replyTo = null
        sending = true
        scope.launch {
            dispatchPending(item)
            sending = false
            typingNames = typingNames.filterNot { it == profile?.device?.name }
            positioned = true
            nearBottom = true
            delay(60)
            val total = buildChatDisplayItems(messages).size + outbox.size
            if (total > 0) listState.animateScrollToItem(total - 1)
        }
    }

    fun startEdit(msg: ChatMessage) {
        editingId = msg.id
        replyTo = null
        input = TextFieldValue(msg.text, TextRange(msg.text.length))
        actionMessage = null
    }

    fun scrollToMessage(messageId: Long) {
        scope.launch {
            var idx = buildChatDisplayItems(messages).indexOfFirst {
                it is ChatDisplayItem.Msg && it.message.id == messageId
            }
            var attempts = 0
            while (idx < 0 && attempts < 4) {
                attempts++
                if (!loadOlderSuspend()) break
                idx = buildChatDisplayItems(messages).indexOfFirst {
                    it is ChatDisplayItem.Msg && it.message.id == messageId
                }
            }
            if (idx >= 0) {
                listState.animateScrollToItem(idx)
                highlightId = messageId
                delay(1_400)
                if (highlightId == messageId) highlightId = null
            }
        }
    }

    val subtitle = chatSubtitle(members, typingNames, serverNowMs)

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(cs.surfaceContainerLowest, cs.background)))
            // Поле ввода не должно уезжать под экранную клавиатуру (edge-to-edge + adjustResize).
            .imePadding(),
    ) {
        // Шапка как в Telegram: назад, аватар группы, название + статус, меню.
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
            }
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Group,
                    contentDescription = null,
                    tint = cs.onPrimaryContainer,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(
                Modifier
                    .weight(1f)
                    .clickable { showMembers = true },
            ) {
                Text(
                    "Семейный чат",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (typingNames.isNotEmpty()) cs.primary else cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { showMembers = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Участники чата")
            }
        }
        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

        Box(Modifier.weight(1f)) {
            when {
                loading && messages.isEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Загружаем переписку…", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }

                messages.isEmpty() && outbox.isEmpty() -> Column(
                    Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(56.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Пока нет сообщений",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Напишите первое — его увидит вся семья",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Двойной тап по сообщению — ❤️\nДолгое нажатие — меню действий",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        start = 6.dp, end = 6.dp, top = 10.dp, bottom = 10.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (loadingOlder) {
                        item(key = "older-loading") {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Загружаем историю…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    items(
                        items = displayItems,
                        key = { item ->
                            when (item) {
                                is ChatDisplayItem.DateHeader -> "date-${item.dayStartMs}"
                                is ChatDisplayItem.Msg -> "msg-${item.message.id}"
                            }
                        },
                    ) { item ->
                        when (item) {
                            is ChatDisplayItem.DateHeader -> {
                                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = cs.surfaceContainerHigh.copy(alpha = 0.85f),
                                    ) {
                                        Text(
                                            chatDateLabel(item.dayStartMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                        )
                                    }
                                }
                            }

                            is ChatDisplayItem.Msg -> ChatMessageRow(
                                msg = item.message,
                                firstInGroup = item.firstInGroup,
                                lastInGroup = item.lastInGroup,
                                mine = item.message.deviceId == myDeviceId,
                                allOthersRead = members
                                    .filter { it.id != myDeviceId }
                                    .all { it.lastReadId >= item.message.id } &&
                                    members.any { it.id != myDeviceId },
                                highlighted = highlightId == item.message.id,
                                onActions = { actionMessage = item.message },
                                onQuickReact = { react(item.message, "❤️") },
                                onReact = { emoji -> react(item.message, emoji) },
                                onJumpToReply = { replyId -> scrollToMessage(replyId) },
                            )
                        }
                    }
                    items(outbox, key = { "pending-${it.id}" }) { pending ->
                        PendingBubble(
                            item = pending,
                            onRetry = {
                                scope.launch {
                                    sending = true
                                    dispatchPending(pending)
                                    sending = false
                                }
                            },
                        )
                    }
                }
            }
            if (!nearBottom && displayItems.isNotEmpty()) {
                Button(
                    onClick = {
                        scope.launch {
                            listState.animateScrollToItem(displayItems.lastIndex)
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp),
                ) {
                    Text("↓ Новые сообщения")
                }
            }
        }

        if (!notifGranted) {
            Surface(color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (!notifAsked) {
                            "Разрешите уведомления, чтобы новые сообщения приходили сразу."
                        } else {
                            "Уведомления выключены — сообщения будут видны только при открытом чате."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        if (!notifAsked && Build.VERSION.SDK_INT >= 33) {
                            notificationPermissionLauncher.launch(
                                Manifest.permission.POST_NOTIFICATIONS
                            )
                        } else {
                            openChatAppDetails()
                        }
                    }) {
                        Text(if (!notifAsked) "Разрешить" else "Открыть настройки")
                    }
                }
            }
        }

        if (errorText != null) {
            Surface(color = cs.errorContainer, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { errorText = null }) {
                        Icon(Icons.Filled.Close, contentDescription = "Закрыть", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Панель ввода как в Telegram: эмодзи, поле, кнопка отправки.
        Surface(color = cs.surface, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
                val editingMsg = editingId?.let { id -> messages.firstOrNull { it.id == id } }
                if (editingId != null) {
                    ChatContextBar(
                        label = "Редактирование",
                        text = editingMsg?.text ?: "",
                        onClose = {
                            editingId = null
                            input = TextFieldValue("")
                        },
                    )
                } else if (replyTo != null) {
                    ChatContextBar(
                        label = replyTo!!.authorName,
                        text = replyPreviewText(replyTo!!),
                        onClose = { replyTo = null },
                    )
                }
                if (showEmoji) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        EmojiTray.forEach { emoji ->
                            Text(
                                emoji,
                                fontSize = 24.sp,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        val sel = input.selection
                                        val newText = input.text.replaceRange(sel.start, sel.end, emoji)
                                        val cursor = sel.start + emoji.length
                                        input = TextFieldValue(newText, TextRange(cursor))
                                    }
                                    .padding(6.dp),
                            )
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    IconButton(onClick = { showEmoji = !showEmoji }) {
                        Text("😊", fontSize = 24.sp)
                    }
                    TextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Сообщение…") },
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            disabledIndicatorColor = Color.Transparent,
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
                        keyboardActions = KeyboardActions.Default,
                        maxLines = 6,
                    )
                    val canSend = input.text.isNotBlank() && !sending
                    Box(
                        Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(if (canSend) cs.primary else cs.surfaceContainerHigh)
                            .clickable(enabled = canSend) { sendCurrent() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (sending) {
                            CircularProgressIndicator(
                                Modifier.size(22.dp),
                                strokeWidth = 2.dp,
                                color = cs.onPrimary,
                            )
                        } else {
                            Icon(
                                Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Отправить",
                                tint = if (canSend) cs.onPrimary else cs.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // Длинное нажатие на сообщение — панель действий как в Telegram.
    actionMessage?.let { msg ->
        val mine = msg.deviceId == myDeviceId
        ModalBottomSheet(
            onDismissRequest = { actionMessage = null },
            sheetState = rememberModalBottomSheetState(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 20.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    QuickReactions.forEach { emoji ->
                        val selected = msg.reactions.any { it.emoji == emoji && it.mine }
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(if (selected) cs.primaryContainer else cs.surfaceContainerHigh)
                                .clickable {
                                    react(msg, emoji)
                                    actionMessage = null
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(emoji, fontSize = 26.sp)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                Spacer(Modifier.height(8.dp))
                ChatActionRow(Icons.AutoMirrored.Outlined.Reply, "Ответить") {
                    replyTo = msg
                    editingId = null
                    actionMessage = null
                }
                ChatActionRow(Icons.Outlined.ContentCopy, "Копировать текст") {
                    clipboard.setText(AnnotatedString(msg.text))
                    actionMessage = null
                }
                if (mine && !msg.isDeleted) {
                    ChatActionRow(Icons.Outlined.Edit, "Изменить") { startEdit(msg) }
                }
                if (mine && !msg.isDeleted) {
                    ChatActionRow(Icons.Outlined.Delete, "Удалить", destructive = true) {
                        actionMessage = null
                        scope.launch {
                            when (val r = withContext(Dispatchers.IO) { graph.api.chatDelete(token, msg.id) }) {
                                is ChatMessageResult.Success ->
                                    messages = mergeChatMessages(messages, listOf(r.message))
                                ChatMessageResult.Unauthorized -> onUnauthorized()
                                is ChatMessageResult.Failure -> errorText = r.message
                            }
                        }
                    }
                }
            }
        }
    }

    if (showMembers) {
        ChatMembersDialog(
            members = members,
            myDeviceId = myDeviceId,
            serverNowMs = serverNowMs,
            onDismiss = { showMembers = false },
        )
    }
}

private fun isChatNotificationsGranted(context: android.content.Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED

private fun chatSubtitle(members: List<ChatMember>, typingNames: List<String>, serverNowMs: Long): String {
    if (typingNames.isNotEmpty()) {
        val names = typingNames.take(2).joinToString(", ")
        val verb = if (typingNames.size == 1) "печатает" else "печатают"
        return if (typingNames.size > 2) "несколько человек печатают…" else "$names $verb…"
    }
    val now = if (serverNowMs > 0) serverNowMs else System.currentTimeMillis()
    val online = members.count { it.lastSeenMs > 0 && now - it.lastSeenMs < 90_000 }
    val total = members.size
    val totalText = if (total > 0) "$total ${pluralRu(total, "участник", "участника", "участников")}" else "семейный чат"
    return if (online > 0) "$online в сети · $totalText" else totalText
}

private fun replyPreviewText(reply: ChatReply): String =
    if (reply.deleted) "Сообщение удалено" else reply.text

private fun replyPreviewText(msg: ChatMessage): String =
    if (msg.isDeleted) "Сообщение удалено" else msg.text

@Composable
private fun ChatContextBar(label: String, text: String, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .height(36.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(cs.primary),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Filled.Close, contentDescription = "Отменить", modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ChatActionRow(
    icon: ImageVector,
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val tint = if (destructive) cs.error else cs.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = tint)
    }
}

@Composable
private fun ChatMembersDialog(
    members: List<ChatMember>,
    myDeviceId: Long,
    serverNowMs: Long,
    onDismiss: () -> Unit,
) {
    val now = if (serverNowMs > 0) serverNowMs else System.currentTimeMillis()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Участники чата") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                if (members.isEmpty()) {
                    Text("Список пока пуст", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                members.forEach { member ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(chatAvatarColor(member.name)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                chatInitials(member.name),
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (member.id == myDeviceId) "${member.name} (вы)" else member.name,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val seen = member.lastSeenMs
                            val status = when {
                                seen > 0L && now - seen < 90_000 -> "в сети"
                                seen > 0L -> "был(а) ${formatAgo(seen, now)}"
                                else -> "ещё не заходил(а)"
                            }
                            Text(
                                status,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Закрыть") }
        },
    )
}

@Composable
private fun PendingBubble(item: PendingChat, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 1.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = cs.primaryContainer.copy(alpha = 0.55f),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clickable(onClick = onRetry),
        ) {
            Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
                if (item.replyText != null) {
                    Text(
                        "${item.replyAuthor ?: ""}: ${item.replyText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    item.text,
                    style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 21.sp),
                    color = cs.onSurface,
                )
                Text(
                    "Не отправлено · нажмите, чтобы повторить",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatMessageRow(
    msg: ChatMessage,
    firstInGroup: Boolean,
    lastInGroup: Boolean,
    mine: Boolean,
    allOthersRead: Boolean,
    highlighted: Boolean,
    onActions: () -> Unit,
    onQuickReact: () -> Unit,
    onReact: (String) -> Unit,
    onJumpToReply: (Long) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dark = isDarkNow()
    val bubbleColor = when {
        msg.isDeleted -> if (dark) cs.surfaceContainerHigh.copy(alpha = 0.6f) else cs.surfaceContainer
        mine -> cs.primaryContainer
        else -> if (dark) cs.surfaceContainerHigh else Color.White
    }
    val textColor = if (msg.isDeleted) cs.onSurfaceVariant else cs.onSurface
    val shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (!mine && lastInGroup) 4.dp else 18.dp,
        bottomEnd = if (mine && lastInGroup) 4.dp else 18.dp,
    )
    val codeBg = textColor.copy(alpha = 0.12f)

    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 1.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            if (firstInGroup) {
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(chatAvatarColor(msg.authorName)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        chatInitials(msg.authorName),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    )
                }
            } else {
                Spacer(Modifier.width(32.dp))
            }
            Spacer(Modifier.width(8.dp))
        }
        Surface(
            shape = shape,
            color = bubbleColor,
            shadowElevation = if (dark) 0.dp else 1.dp,
            border = if (highlighted) {
                androidx.compose.foundation.BorderStroke(2.dp, cs.primary)
            } else {
                null
            },
            modifier = Modifier
                .widthIn(max = 300.dp)
                .combinedClickable(
                    onClick = {},
                    onDoubleClick = { if (!msg.isDeleted) onQuickReact() },
                    onLongClick = onActions,
                ),
        ) {
            Column(Modifier.padding(horizontal = 11.dp, vertical = 8.dp)) {
                if (!mine && firstInGroup && !msg.isDeleted) {
                    Text(
                        msg.authorName,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = chatAvatarColor(msg.authorName),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
                msg.replyTo?.let { reply ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(textColor.copy(alpha = 0.08f))
                            .clickable { onJumpToReply(reply.id) }
                            .padding(3.dp),
                    ) {
                        Box(
                            Modifier
                                .width(3.dp)
                                .height(30.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(chatAvatarColor(reply.authorName)),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                reply.authorName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = chatAvatarColor(reply.authorName),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                replyPreviewText(reply),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                    }
                    Spacer(Modifier.height(5.dp))
                }
                if (msg.isDeleted) {
                    Text(
                        "Сообщение удалено",
                        style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic),
                        color = cs.onSurfaceVariant,
                    )
                } else {
                    Text(
                        chatFormatted(msg.text, codeBg),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 21.sp),
                        color = textColor,
                    )
                }
                Row(
                    Modifier.align(Alignment.End).padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (msg.editedAt != null && !msg.isDeleted) {
                        Text(
                            "изм. ",
                            style = MaterialTheme.typography.labelSmall,
                            color = textColor.copy(alpha = 0.55f),
                        )
                    }
                    Text(
                        chatTimeLabel(msg.createdMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = textColor.copy(alpha = 0.55f),
                    )
                    if (mine && !msg.isDeleted) {
                        Icon(
                            if (allOthersRead) Icons.Filled.DoneAll else Icons.Filled.Check,
                            contentDescription = if (allOthersRead) "Прочитано всеми" else "Доставлено",
                            tint = if (allOthersRead) cs.primary else textColor.copy(alpha = 0.55f),
                            modifier = Modifier.padding(start = 3.dp).size(15.dp),
                        )
                    }
                }
                if (msg.reactions.isNotEmpty() && !msg.isDeleted) {
                    Row(
                        Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        msg.reactions.forEach { reaction ->
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (reaction.mine) cs.primary.copy(alpha = 0.30f)
                                        else textColor.copy(alpha = 0.10f)
                                    )
                                    .clickable { onReact(reaction.emoji) }
                                    .heightIn(min = 36.dp)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(reaction.emoji, fontSize = 14.sp)
                                if (reaction.count > 1) {
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        reaction.count.toString(),
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = textColor,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
