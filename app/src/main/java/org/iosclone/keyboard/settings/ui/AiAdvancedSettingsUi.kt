package org.iosclone.keyboard.settings.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.iosclone.keyboard.i18n.tr
import org.iosclone.keyboard.settings.KeyboardPreferences
import org.iosclone.keyboard.writingtools.AiDiagnostics
import org.iosclone.keyboard.writingtools.AiErrors
import org.iosclone.keyboard.writingtools.AiHeader
import org.iosclone.keyboard.writingtools.GeminiWritingToolsClient
import org.json.JSONObject

/**
 * Optional Advanced settings for the user's own OpenAI-compatible AI service:
 * extra headers, request parameters, timeouts and Test Connection. Hidden for Gemini.
 */
@Composable
fun CustomAiAdvancedSection(prefs: KeyboardPreferences, dialogs: SettingsDialogs) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var headers by remember { mutableStateOf(prefs.customAiHeaders) }
    var temperature by remember { mutableStateOf(prefs.customAiTemperature) }
    var maxTokens by remember { mutableStateOf(prefs.customAiMaxTokens) }
    var reasoning by remember { mutableStateOf(prefs.customAiReasoningEffort) }
    var extraJson by remember { mutableStateOf(prefs.customAiExtraJson) }
    var connectTimeout by remember { mutableIntStateOf(prefs.customAiConnectTimeoutSec) }
    var readTimeout by remember { mutableIntStateOf(prefs.customAiReadTimeoutSec) }
    var testing by remember { mutableStateOf(false) }

    IOSSectionHeader(title = "Advanced")
    IOSGroupedCard {
        IOSSettingsActionRow(
            title = "Test Connection",
            subtitle = "Sends a short test message, never your text, to check the address, key, model and headers",
            trailingText = if (testing) "Testing…" else null,
            onClick = {
                if (testing) return@IOSSettingsActionRow
                val baseUrl = prefs.customAiBaseUrl
                val model = prefs.customAiModel
                if (baseUrl.isBlank() || model.isBlank()) {
                    dialogs.alert(IOSAlertSpec(
                        title = "Test Connection",
                        message = "Set the server address and model first.",
                        confirmText = "OK"
                    ))
                    return@IOSSettingsActionRow
                }
                testing = true
                scope.launch {
                    val options = prefs.customAiRequestOptions()
                    val result = GeminiWritingToolsClient(context).testConnection(baseUrl, prefs.customAiKey, model, options)
                    testing = false
                    result.fold(
                        onSuccess = { res ->
                            val message = tr("The server answered (HTTP {0}). The address, authentication (when needed), model and response parsing work.")
                                .replace("{0}", res.httpStatus.toString())
                            dialogs.overlay {
                                AiTestResultDialog(passed = true, message = message, details = null) { dialogs.close() }
                            }
                        },
                        onFailure = { e ->
                            val details = AiDiagnostics.from(e, prefs.aiSensitiveValues() + options.sensitiveValues())
                                ?.format()?.takeIf { it.isNotBlank() }
                            dialogs.overlay {
                                AiTestResultDialog(passed = false, message = AiErrors.message(e), details = details) { dialogs.close() }
                            }
                        }
                    )
                }
            }
        )
        IOSSettingsActionRow(
            title = "Custom Headers",
            subtitle = "Extra request headers, e.g. a provider session ID. Values are hidden and kept out of errors and backups",
            trailingText = if (headers.isEmpty()) "Not Set" else "${headers.size}",
            onClick = {
                dialogs.overlay {
                    CustomHeadersSheet(
                        initial = headers,
                        onDone = { updated ->
                            prefs.customAiHeaders = updated
                            headers = prefs.customAiHeaders
                            dialogs.close()
                        }
                    )
                }
            }
        )
        IOSSettingsActionRow(
            title = "Temperature",
            subtitle = "Leave empty to leave it out. The default is 0.3",
            trailingText = temperature.ifBlank { "Not Set" },
            onClick = {
                dialogs.alert(IOSAlertSpec(
                    title = "Temperature",
                    message = "A number from 0 to 2, or leave empty to leave it out. The default is 0.3.",
                    inputInitial = temperature, inputHint = "0.3",
                    confirmText = "Save", dismissText = "Cancel",
                    onConfirm = { v ->
                        val text = v.trim()
                        val num = text.toDoubleOrNull()
                        if (text.isNotEmpty() && (num == null || num < 0.0 || num > 2.0)) {
                            dialogs.alert(IOSAlertSpec(title = "Temperature", message = "Use a number from 0 to 2, or leave it empty.", confirmText = "OK"))
                        } else {
                            prefs.customAiTemperature = text
                            temperature = prefs.customAiTemperature
                        }
                    }
                ))
            }
        )
        IOSSettingsActionRow(
            title = "Maximum Output Tokens",
            subtitle = "Leave empty to leave it out",
            trailingText = maxTokens.ifBlank { "Not Set" },
            onClick = {
                dialogs.alert(IOSAlertSpec(
                    title = "Maximum Output Tokens",
                    message = "A whole number above 0, or leave it empty to leave it out.",
                    inputInitial = maxTokens, inputHint = "e.g. 1024",
                    confirmText = "Save", dismissText = "Cancel",
                    onConfirm = { v ->
                        val text = v.trim()
                        val num = text.toIntOrNull()
                        if (text.isNotEmpty() && (num == null || num <= 0)) {
                            dialogs.alert(IOSAlertSpec(title = "Maximum Output Tokens", message = "Use a whole number above 0, or leave it empty.", confirmText = "OK"))
                        } else {
                            prefs.customAiMaxTokens = text
                            maxTokens = prefs.customAiMaxTokens
                        }
                    }
                ))
            }
        )
        IOSSettingsActionRow(
            title = "Reasoning Effort",
            trailingText = when (reasoning) {
                "low" -> "Low"
                "medium" -> "Medium"
                "high" -> "High"
                else -> "Off"
            },
            onClick = {
                val opts = listOf("Off", "Low", "Medium", "High")
                val current = opts.indexOfFirst { it.equals(reasoning, ignoreCase = true) }.coerceAtLeast(0)
                dialogs.sheet(IOSActionSheetSpec(title = "Reasoning Effort", options = opts, selectedIndex = current) { which ->
                    val value = if (which == 0) "" else opts[which].lowercase()
                    prefs.customAiReasoningEffort = value
                    reasoning = prefs.customAiReasoningEffort
                })
            }
        )
        IOSSettingsActionRow(
            title = "Provider JSON Fields",
            subtitle = "Add fields your provider needs, as a JSON object",
            trailingText = if (extraJson.isBlank()) "Not Set" else "Configured",
            onClick = {
                dialogs.overlay {
                    AiExtraJsonDialog(
                        initial = extraJson,
                        onCancel = { dialogs.close() },
                        onSave = { value ->
                            prefs.customAiExtraJson = value
                            extraJson = prefs.customAiExtraJson
                            dialogs.close()
                        }
                    )
                }
            }
        )
        IOSSettingsActionRow(
            title = "Connect Timeout",
            trailingText = "$connectTimeout s",
            onClick = {
                dialogs.alert(IOSAlertSpec(
                    title = "Connect Timeout",
                    message = "Seconds to wait for the server to answer a new connection (1 to 300).",
                    inputInitial = connectTimeout.toString(), inputHint = "12",
                    confirmText = "Save", dismissText = "Cancel",
                    onConfirm = { v ->
                        val num = v.trim().toIntOrNull()
                        if (num == null || num !in 1..300) {
                            dialogs.alert(IOSAlertSpec(title = "Connect Timeout", message = "Use a number from 1 to 300 seconds.", confirmText = "OK"))
                        } else {
                            prefs.customAiConnectTimeoutSec = num
                            connectTimeout = prefs.customAiConnectTimeoutSec
                        }
                    }
                ))
            }
        )
        IOSSettingsActionRow(
            title = "Read Timeout",
            subtitle = "Useful for slow local models or long reasoning",
            trailingText = "$readTimeout s",
            onClick = {
                dialogs.alert(IOSAlertSpec(
                    title = "Read Timeout",
                    message = "Seconds to wait for the answer after connecting (1 to 300).",
                    inputInitial = readTimeout.toString(), inputHint = "60",
                    confirmText = "Save", dismissText = "Cancel",
                    onConfirm = { v ->
                        val num = v.trim().toIntOrNull()
                        if (num == null || num !in 1..300) {
                            dialogs.alert(IOSAlertSpec(title = "Read Timeout", message = "Use a number from 1 to 300 seconds.", confirmText = "OK"))
                        } else {
                            prefs.customAiReadTimeoutSec = num
                            readTimeout = prefs.customAiReadTimeoutSec
                        }
                    }
                ))
            },
            showDivider = false
        )
    }
}

/** Manage custom request headers. Saved values are masked and never shown again. */
@Composable
fun CustomHeadersSheet(initial: List<AiHeader>, onDone: (List<AiHeader>) -> Unit) = CompactDialogText {
    val dark = isSystemInDarkTheme()
    val text = if (dark) IOSDarkText else IOSLightText
    val sub = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary
    var list by remember { mutableStateOf(initial) }
    var editing by remember { mutableStateOf<Int?>(null) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun resetForm() { editing = null; name = ""; value = ""; error = null }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).tapOutsideToClose { onDone(list) },
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(16.dp).widthIn(max = 440.dp).fillMaxWidth()
                .clip(RoundedCornerShape(16.dp)).background(if (dark) IOSDarkCardBackground else IOSLightCardBackground)
                .keepTapsInside().padding(16.dp).testTag("ai_headers_sheet")
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Custom Headers"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = text, modifier = Modifier.weight(1f))
                Text(tr("Done"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = glassAccent(dark),
                    modifier = Modifier.clickable { onDone(list) })
            }
            Text(tr("Header values are hidden and never included in errors or backups."),
                fontSize = 12.sp, color = sub, modifier = Modifier.padding(top = 6.dp))
            if (list.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                    list.forEachIndexed { index, h ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                editing = index; name = h.name; value = ""; error = null
                            }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(h.name, fontSize = 15.sp, color = text)
                                Text("••••••••", fontSize = 12.sp, color = sub)
                            }
                            Text(tr("Delete"), fontSize = 14.sp, color = Color(0xFFFF3B30),
                                modifier = Modifier.clickable {
                                    list = list.filterIndexed { i, _ -> i != index }
                                    if (editing == index) resetForm() else if ((editing ?: -1) > index) editing = editing!! - 1
                                }.padding(6.dp))
                        }
                    }
                }
            } else {
                Text(tr("No custom headers."), fontSize = 13.sp, color = sub, modifier = Modifier.padding(top = 10.dp))
            }
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = name,
                onValueChange = { name = it; error = null },
                singleLine = true,
                textStyle = TextStyle(color = text, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(if (dark) Color(0xFF2C2C2E) else Color(0xFFEFEFF4)).padding(10.dp)
                    .testTag("header_name_field"),
                decorationBox = { inner ->
                    Box {
                        if (name.isEmpty()) Text(tr("Header name"), fontSize = 14.sp, color = sub)
                        inner()
                    }
                }
            )
            Spacer(Modifier.height(8.dp))
            BasicTextField(
                value = value,
                onValueChange = { value = it; error = null },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = TextStyle(color = text, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                    .background(if (dark) Color(0xFF2C2C2E) else Color(0xFFEFEFF4)).padding(10.dp)
                    .testTag("header_value_field"),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            val hint = if (editing != null) tr("Leave empty to keep the saved value") else tr("Header value")
                            Text(hint, fontSize = 14.sp, color = sub)
                        }
                        inner()
                    }
                }
            )
            error?.let { Text(tr(it), fontSize = 12.sp, color = Color(0xFFFF3B30), modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (editing != null) {
                    Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (dark) Color(0xFF2C2C2E) else Color(0xFFE9E9EE))
                        .clickable { resetForm() }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(tr("Cancel"), fontSize = 15.sp, color = text)
                    }
                }
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(glassAccent(dark))
                        .clickable {
                            val n = name.trim()
                            val v = value.trim()
                            if (!AiHeader.isAllowedName(n)) {
                                error = "Header names can use letters, numbers and dashes."
                            } else if (v.isEmpty() && editing == null) {
                                error = "Enter a header value."
                            } else if (v.any { it == '\r' || it == '\n' }) {
                                error = "Header values must be one line."
                            } else {
                                val oldIndex = editing
                                val savedValue = if (v.isEmpty() && oldIndex != null) list[oldIndex].value else v
                                val updated = list.toMutableList()
                                if (oldIndex != null) updated[oldIndex] = AiHeader(n, savedValue)
                                else {
                                    val existing = updated.indexOfFirst { it.name.equals(n, ignoreCase = true) }
                                    if (existing >= 0) updated[existing] = AiHeader(n, savedValue) else updated.add(AiHeader(n, savedValue))
                                }
                                list = updated
                                resetForm()
                            }
                        }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(tr("Save"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}

/** Edit provider-specific top-level JSON fields for the request body. */
@Composable
fun AiExtraJsonDialog(initial: String, onCancel: () -> Unit, onSave: (String) -> Unit) = CompactDialogText {
    val dark = isSystemInDarkTheme()
    val text = if (dark) IOSDarkText else IOSLightText
    val sub = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary
    var value by remember { mutableStateOf(initial) }
    val trimmed = value.trim()
    val valid = trimmed.isEmpty() || try { JSONObject(trimmed); true } catch (_: Exception) { false }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).tapOutsideToClose(onCancel),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(16.dp).widthIn(max = 460.dp).fillMaxWidth()
                .clip(RoundedCornerShape(16.dp)).background(if (dark) IOSDarkCardBackground else IOSLightCardBackground)
                .keepTapsInside().padding(16.dp).testTag("ai_extra_json_dialog")
        ) {
            Text(tr("Provider JSON Fields"), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = text)
            Text(tr("Use a JSON object, e.g. {\"seed\": 7}. Leave empty to remove it."),
                fontSize = 12.sp, color = sub, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value = value,
                onValueChange = { value = it },
                textStyle = TextStyle(color = text, fontSize = 14.sp, fontFamily = FontFamily.Monospace, lineHeight = 20.sp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 200.dp).clip(RoundedCornerShape(8.dp))
                    .background(if (dark) Color(0xFF2C2C2E) else Color(0xFFEFEFF4)).padding(10.dp)
                    .testTag("ai_extra_json_field")
            )
            if (!valid) Text(tr("That isn't a JSON object."), fontSize = 12.sp, color = Color(0xFFFF3B30),
                modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (dark) Color(0xFF2C2C2E) else Color(0xFFE9E9EE))
                    .clickable { onCancel() }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Text(tr("Cancel"), fontSize = 16.sp, color = text)
                }
                Box(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (valid) glassAccent(dark) else Color(0xFF8E8E93))
                    .clickable(enabled = valid) {
                        onSave(if (trimmed.isEmpty()) "" else JSONObject(trimmed).toString())
                    }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                    Text(tr("Save"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                }
            }
        }
    }
}

/** Result of Test Connection: friendly summary plus expandable, copyable details. */
@Composable
fun AiTestResultDialog(passed: Boolean, message: String, details: String?, onClose: () -> Unit) = CompactDialogText {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val text = if (dark) IOSDarkText else IOSLightText
    val sub = if (dark) IOSDarkTextSecondary else IOSLightTextSecondary
    var expanded by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)).tapOutsideToClose(onClose),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.systemBarsPadding().imePadding().padding(20.dp).widthIn(max = 340.dp).fillMaxWidth()
                .clip(RoundedCornerShape(16.dp)).background(if (dark) IOSDarkCardBackground else IOSLightCardBackground)
                .keepTapsInside().padding(18.dp).testTag("ai_test_result")
        ) {
            Text(tr(if (passed) "Connection Works" else "Connection Failed"),
                fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = text)
            Spacer(Modifier.height(6.dp))
            Text(message, fontSize = 14.sp, color = sub)
            if (details != null && details.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(tr(if (expanded) "Hide Details" else "Show Details"), fontSize = 14.sp, color = glassAccent(dark),
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { expanded = !expanded }.padding(vertical = 4.dp))
                if (expanded) {
                    Spacer(Modifier.height(6.dp))
                    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(8.dp)).background(if (dark) Color(0xFF2C2C2E) else Color(0xFFEFEFF4))
                        .padding(10.dp).testTag("ai_test_details")) {
                        SelectionContainer {
                            Text(details, fontSize = 12.sp, color = text, fontFamily = FontFamily.Monospace, lineHeight = 17.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(tr("Copy Details"), fontSize = 14.sp, color = glassAccent(dark), fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@clickable
                            cm.setPrimaryClip(ClipData.newPlainText("AI connection details", details))
                        }.padding(vertical = 4.dp))
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(glassAccent(dark))
                .clickable { onClose() }.padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
                Text(tr("Done"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
        }
    }
}
