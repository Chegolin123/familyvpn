package ru.nexgate.vpnapp.ui

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.BuildConfig
import ru.nexgate.vpnapp.EnrollOutcome
import ru.nexgate.vpnapp.data.InviteLink

/** Ошибки сети показываем спокойнее (янтарным): их исправляет повтор, а не новая ссылка. */
private fun isRetryableEnrollError(text: String): Boolean =
    text.startsWith("Нет связи с сервером") || text.startsWith("Слишком много попыток")

@Composable
fun OnboardingScreen(graph: AppGraph, initialCode: String?, onCodeConsumed: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme

    // initialCode — токен из deep link/https-ссылки (MainActivity уже распарсил); показываем как ссылку.
    fun linkFromToken(raw: String?): String =
        raw?.takeIf { it.isNotBlank() }?.let { value ->
            InviteLink.extractToken(value)?.let { InviteLink.pageUrl(it, BuildConfig.API_BASE_URL) } ?: value
        }.orEmpty()

    var linkInput by rememberSaveable { mutableStateOf(linkFromToken(initialCode)) }
    LaunchedEffect(initialCode) {
        if (!initialCode.isNullOrBlank()) {
            linkInput = linkFromToken(initialCode)
            onCodeConsumed()
        }
    }
    val defaultName = "Мой телефон"
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pasteHint by remember { mutableStateOf<String?>(null) }

    val token = InviteLink.extractToken(linkInput)
    val linkLooksWrong = linkInput.isNotBlank() && token == null

    fun applyPasted(raw: String) {
        val pastedToken = InviteLink.extractToken(raw)
        if (pastedToken != null) {
            val trimmed = raw.trim()
            // Если вставили ссылку — показываем её; если только токен — собираем ссылку-приглашение.
            linkInput = if (trimmed.contains("://")) {
                trimmed.take(512)
            } else {
                InviteLink.pageUrl(pastedToken, BuildConfig.API_BASE_URL)
            }
            error = null
            pasteHint = null
            focus.clearFocus()
        } else {
            pasteHint = "В буфере обмена нет ссылки-приглашения. Скопируйте её из сообщения владельца и нажмите ещё раз."
        }
    }

    fun pasteLink() {
        applyPasted(clipboard.getText()?.text.orEmpty())
    }

    fun submit() {
        val currentToken = InviteLink.extractToken(linkInput) ?: return
        if (busy) return
        focus.clearFocus()
        scope.launch {
            busy = true
            error = null
            when (val result = graph.enroll(currentToken, name)) {
                is EnrollOutcome.Success -> Unit
                is EnrollOutcome.Failure -> error = result.message
            }
            busy = false
        }
    }

    // Баннер ошибки или крупный системный шрифт удлиняют форму — планета на это время уходит вниз,
    // чтобы не закрывать кнопку и примечание.
    val fontScale = LocalDensity.current.fontScale
    PlanetStageScreen(planetLift = if (error != null || linkLooksWrong || fontScale > 1.15f) 56.dp else 0.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(16.dp))
            BrandMark(size = 64.dp)
            Spacer(Modifier.height(20.dp))
            Text("Семейный VPN", style = MaterialTheme.typography.headlineSmall, color = cs.onBackground)
            Spacer(Modifier.height(8.dp))
            Text(
                "Откройте ссылку-приглашение от владельца — приложение подключится само. Ссылку можно и вставить сюда.",
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))

            FieldLabel("Ссылка-приглашение", Modifier.fillMaxWidth())
            AppTextField(
                value = linkInput,
                onValueChange = { value ->
                    linkInput = value.take(512)
                    error = null
                    pasteHint = null
                },
                placeholder = "https://…/invite/…",
                enabled = !busy,
                isError = linkLooksWrong || (error != null && !isRetryableEnrollError(error!!)),
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next,
                ),
                trailing = {
                    if (linkInput.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                linkInput = ""
                                error = null
                                pasteHint = null
                            },
                            enabled = !busy,
                        ) {
                            Icon(Icons.Outlined.Cancel, contentDescription = "Очистить")
                        }
                    } else {
                        TextButton(onClick = { pasteLink() }, enabled = !busy) {
                            Icon(
                                Icons.Outlined.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Вставить")
                        }
                    }
                },
            )
            val looksWrong = linkLooksWrong
            val hintText = when {
                pasteHint != null -> pasteHint!!
                looksWrong -> "Это не похоже на ссылку-приглашение. Скопируйте ссылку от владельца целиком."
                token != null && linkInput.isNotBlank() -> "Приглашение распознано — можно подключать."
                linkInput.isBlank() ->
                    "Вставьте ссылку-приглашение от владельца — кнопка ниже станет активной."
                else -> "Ссылка выглядит так: https://…/invite/…"
            }
            if (looksWrong) {
                Text(
                    hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp),
                )
            } else {
                Text(
                    hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (token != null && linkInput.isNotBlank()) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp),
                )
            }
            Spacer(Modifier.height(20.dp))

            FieldLabel("Имя устройства", Modifier.fillMaxWidth())
            AppTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                placeholder = "Например: Телефон мамы",
                enabled = !busy,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Sentences,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            FieldHint("Так этот телефон будет назван у владельца VPN.")
            Spacer(Modifier.height(20.dp))

            error?.let { text ->
                InlineBanner(
                    kind = if (isRetryableEnrollError(text)) BannerKind.Warning else BannerKind.Error,
                    text = text,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
            }

            ActionButton(
                text = if (busy) "Подключение…" else "Подключить устройство",
                onClick = { submit() },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && token != null,
                busy = busy,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Ключи доступа не покидают этот телефон.",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
