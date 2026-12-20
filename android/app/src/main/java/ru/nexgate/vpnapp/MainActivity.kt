package ru.nexgate.vpnapp

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.nexgate.vpnapp.data.ChatNotifier
import ru.nexgate.vpnapp.data.ChatPushService
import ru.nexgate.vpnapp.data.InviteLink
import ru.nexgate.vpnapp.ui.FamilyVpnTheme
import ru.nexgate.vpnapp.ui.MainContent
import ru.nexgate.vpnapp.ui.OnboardingScreen
import ru.nexgate.vpnapp.ui.RevokedScreen

/** Корневые экраны приложения; смена экрана проявляется, а не мигает. */
private enum class RootScreen { Onboarding, Revoked, Main }

class MainActivity : ComponentActivity() {

    private var pendingCode by mutableStateOf<String?>(null)

    /** Тап по уведомлению о сообщении: MainContent переключится на экран чата. */
    private var openChatRequested by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Контент идёт под системными панелями, экраны сами учитывают отступы (systemBarsPadding).
        // Тема приложения тёмная по умолчанию, поэтому панели тоже тёмные (светлые значки).
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        handleIntent(intent)
        val graph = (application as App).graph
        // Зарегистрированное устройство: мгновенные push-уведомления чата и
        // запрос разрешения на уведомления, если его ещё нет (Android 13+).
        if (!graph.store.token.isNullOrBlank()) {
            runCatching { ChatPushService.start(this) }
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                // Совместимость с Activity.requestPermissions (не Compose-лаунчер) —
                // срабатывает один раз на запуск, ChatScreen дублирует запрос при открытии.
                @Suppress("DEPRECATION")
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
        setContent {
            FamilyVpnTheme {
                val enrolled by graph.enrolled.collectAsState()
                val revoked by graph.revoked.collectAsState()
                val revokedReason by graph.revokedReason.collectAsState()
                val profile by graph.profile.collectAsState()
                val screen = when {
                    !enrolled -> RootScreen.Onboarding
                    revoked -> RootScreen.Revoked
                    else -> RootScreen.Main
                }
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(120)) },
                    label = "root",
                ) { current ->
                    when (current) {
                        RootScreen.Onboarding -> OnboardingScreen(
                            graph = graph,
                            initialCode = pendingCode,
                            onCodeConsumed = { pendingCode = null },
                        )
                        RootScreen.Revoked -> RevokedScreen(graph = graph, reason = revokedReason)
                        RootScreen.Main -> MainContent(
                            graph = graph,
                            profile = profile,
                            openChatRequest = openChatRequested,
                            onOpenChatConsumed = { openChatRequested = false },
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(ChatNotifier.EXTRA_OPEN_CHAT, false) == true) {
            openChatRequested = true
        }
        val data = intent?.data ?: return
        // Принимаем deep link vpnapp://enroll?code=… и ссылку https://…/invite/<токен>.
        val token = InviteLink.extractToken(data.toString()) ?: return
        pendingCode = token
    }
}
