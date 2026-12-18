package ru.nexgate.vpnapp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ru.nexgate.vpnapp.ui.FamilyVpnTheme
import ru.nexgate.vpnapp.ui.MainContent
import ru.nexgate.vpnapp.ui.OnboardingScreen
import ru.nexgate.vpnapp.ui.RevokedScreen

class MainActivity : ComponentActivity() {

    private var pendingCode by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIntent(intent)
        val graph = (application as App).graph
        setContent {
            FamilyVpnTheme {
                val enrolled by graph.enrolled.collectAsState()
                val revoked by graph.revoked.collectAsState()
                val revokedReason by graph.revokedReason.collectAsState()
                val profile by graph.profile.collectAsState()
                when {
                    !enrolled -> OnboardingScreen(
                        graph = graph,
                        initialCode = pendingCode,
                        onCodeConsumed = { pendingCode = null },
                    )
                    revoked -> RevokedScreen(graph = graph, reason = revokedReason)
                    else -> MainContent(graph = graph, profile = profile)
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
        val data = intent?.data ?: return
        if (data.scheme == "vpnapp" && data.host == "enroll") {
            val code = data.getQueryParameter("code")
            if (!code.isNullOrBlank()) pendingCode = code
        }
    }
}
