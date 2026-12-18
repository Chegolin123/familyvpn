package ru.nexgate.vpnapp.ui

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import ru.nexgate.vpnapp.AppGraph
import ru.nexgate.vpnapp.EnrollOutcome

/** Код приглашения показываем как «XXXX-XXXX»: дефис ставится сам. Сервер принимает код и без него. */
internal fun formatInviteCode(raw: String): String {
    val code = raw.uppercase().filter { it.isLetterOrDigit() }.take(8)
    return if (code.length > 4) "${code.take(4)}-${code.drop(4)}" else code
}

/** Ошибки сети показываем спокойнее (янтарным): их исправляет повтор, а не новый код. */
private fun isRetryableEnrollError(text: String): Boolean =
    text.startsWith("Нет связи с сервером") || text.startsWith("Слишком много попыток")

@Composable
fun OnboardingScreen(graph: AppGraph, initialCode: String?, onCodeConsumed: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val cs = MaterialTheme.colorScheme
    var code by rememberSaveable { mutableStateOf(formatInviteCode(initialCode.orEmpty())) }
    LaunchedEffect(initialCode) {
        if (!initialCode.isNullOrBlank()) {
            code = formatInviteCode(initialCode!!)
            onCodeConsumed()
        }
    }
    val defaultName = remember {
        "${Build.MANUFACTURER} ${Build.MODEL}".trim().replaceFirstChar { it.uppercase() }
    }
    var name by rememberSaveable { mutableStateOf(defaultName) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var pasteHint by remember { mutableStateOf<String?>(null) }
    val codeReady = code.count { it.isLetterOrDigit() } >= 6

    fun pasteCode() {
        val pasted = formatInviteCode(clipboard.getText()?.text.orEmpty())
        if (pasted.count { it.isLetterOrDigit() } >= 6) {
            code = pasted
            error = null
            pasteHint = null
            focus.clearFocus()
        } else {
            pasteHint = "В буфере обмена нет кода. Скопируйте код из сообщения с приглашением и нажмите ещё раз."
        }
    }

    fun submit() {
        if (busy || !codeReady) return
        focus.clearFocus()
        scope.launch {
            busy = true
            error = null
            when (val result = graph.enroll(code, name)) {
                is EnrollOutcome.Success -> Unit
                is EnrollOutcome.Failure -> error = result.message
            }
            busy = false
        }
    }

    // Баннер ошибки или крупный системный шрифт удлиняют форму — планета на это время уходит вниз,
    // чтобы не закрывать кнопку и примечание.
    val fontScale = LocalDensity.current.fontScale
    PlanetStageScreen(planetLift = if (error != null || fontScale > 1.15f) 56.dp else 0.dp) {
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
                "Введите код из приглашения — приложение сделает всё само.",
                style = MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))

            FieldLabel("Код приглашения", Modifier.fillMaxWidth())
            AppTextField(
                value = code,
                onValueChange = { value ->
                    code = formatInviteCode(value)
                    error = null
                },
                placeholder = "XXXX-XXXX",
                enabled = !busy,
                isError = error != null && !isRetryableEnrollError(error!!),
                textStyle = MaterialTheme.typography.headlineSmall
                    .merge(TabularNumbers)
                    .copy(fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp, textAlign = TextAlign.Center),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Next,
                ),
                trailing = {
                    IconButton(
                        onClick = {
                            if (code.isNotEmpty()) {
                                code = ""
                                error = null
                            } else {
                                pasteCode()
                            }
                        },
                        enabled = !busy,
                    ) {
                        if (code.isNotEmpty()) {
                            Icon(Icons.Outlined.Cancel, contentDescription = "Очистить")
                        } else {
                            Icon(Icons.Outlined.ContentPaste, contentDescription = "Вставить код из буфера обмена")
                        }
                    }
                },
            )
            FieldHint(pasteHint ?: "Например: K7MP-2QXR. Код прислал владелец.")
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
                enabled = !busy && codeReady,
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
