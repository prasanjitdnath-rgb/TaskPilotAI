@file:OptIn(ExperimentalMaterial3Api::class)

package com.taskpilot.ai.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.text.KeyboardOptions
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.TemplateStore

private fun summary(a: MacroAction) = when (a.type) {
    ActionType.TAP -> "Tap (${a.x.toInt()}, ${a.y.toInt()})"
    ActionType.LONG_PRESS -> "Long press (${a.x.toInt()}, ${a.y.toInt()})"
    ActionType.SWIPE -> "Swipe (${a.x.toInt()},${a.y.toInt()}) → (${a.x2.toInt()},${a.y2.toInt()})"
    ActionType.DELAY -> "Wait"
    ActionType.CLICK_TEXT -> "Tap text “${a.text}”"
    ActionType.BACK -> "Back"
    ActionType.HOME -> "Home"
    ActionType.OPEN_APP -> "Open ${a.text}"
    ActionType.IMAGE_CLICK -> "Find image & tap" + if (a.text.isNotEmpty()) ", then type “${a.text}”" else ""
    ActionType.TYPE_TEXT -> "Type “${a.text}”"
}

@Composable
fun StepEditorDialog(macro: MacroEntity, onDismiss: () -> Unit, onSave: (List<MacroAction>) -> Unit) {
    val steps = remember { mutableStateListOf<MacroAction>().apply { addAll(macro.actions()) } }
    var edit by remember { mutableStateOf<Int?>(null) }
    val ctx = LocalContext.current

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Rounded.Close, null) }
                    Text(macro.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
                    Button(onClick = { onSave(steps.toList()) }, shape = RoundedCornerShape(12.dp)) { Text("Save") }
                }
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(steps) { i, a ->
                        Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
                            if (a.type == ActionType.IMAGE_CLICK) {
                                val bmp = remember(a.template) { TemplateStore.load(ctx, a.template)?.asImageBitmap() }
                                Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Surface2)) {
                                    if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                                }
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}. ${summary(a)}", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text("wait ${a.delayMs} ms first" + if (a.stopOnFail) " · stops on fail" else "", fontSize = 11.sp, color = Muted)
                            }
                            IconButton({ if (i > 0) { val t = steps[i]; steps[i] = steps[i - 1]; steps[i - 1] = t } }) { Icon(Icons.Rounded.KeyboardArrowUp, null, tint = Muted) }
                            IconButton({ if (i < steps.lastIndex) { val t = steps[i]; steps[i] = steps[i + 1]; steps[i + 1] = t } }) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Muted) }
                            IconButton({ edit = i }) { Icon(Icons.Rounded.Edit, null, tint = Mint) }
                            IconButton({ steps.removeAt(i) }) { Icon(Icons.Rounded.Delete, null, tint = Danger) }
                        } }
                    }
                }
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip({ steps += MacroAction(ActionType.TYPE_TEXT, text = "Hello"); edit = steps.lastIndex },
                        { Text("+ Type text") }, leadingIcon = { Icon(Icons.Rounded.Keyboard, null, Modifier.size(16.dp)) })
                    AssistChip({ steps += MacroAction(ActionType.DELAY, delayMs = 1000) }, { Text("+ Wait 1s") })
                    AssistChip({ steps += MacroAction(ActionType.BACK) }, { Text("+ Back") })
                }
            }
        }
    }

    edit?.let { idx ->
        val a = steps[idx]
        var delayTxt by remember(idx) { mutableStateOf(a.delayMs.toString()) }
        var text by remember(idx) { mutableStateOf(a.text) }
        var th by remember(idx) { mutableFloatStateOf(a.threshold) }
        var timeout by remember(idx) { mutableStateOf((a.timeoutMs / 1000).toString()) }
        var stop by remember(idx) { mutableStateOf(a.stopOnFail) }
        val hasText = a.type in listOf(ActionType.IMAGE_CLICK, ActionType.TYPE_TEXT, ActionType.CLICK_TEXT, ActionType.OPEN_APP)
        AlertDialog(onDismissRequest = { edit = null }, containerColor = Surface1, title = { Text(summary(a), fontSize = 16.sp) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(delayTxt, { delayTxt = it.filter(Char::isDigit) }, label = { Text("Wait before step (ms)") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                if (hasText) OutlinedTextField(text, { text = it },
                    label = { Text(when (a.type) {
                        ActionType.IMAGE_CLICK -> "Text to type after clicking (optional)"
                        ActionType.TYPE_TEXT -> "Text to enter"
                        ActionType.CLICK_TEXT -> "Visible label to tap"
                        else -> "Package name" }) })
                if (a.type == ActionType.IMAGE_CLICK) {
                    Text("Match strictness: ${(th * 100).toInt()}%", fontSize = 12.sp, color = Muted)
                    Slider(th, { th = it }, valueRange = 0.6f..1f)
                    OutlinedTextField(timeout, { timeout = it.filter(Char::isDigit) }, label = { Text("Keep searching for (seconds)") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(stop, { stop = it }); Spacer(Modifier.width(8.dp)); Text("Stop macro if this step fails", fontSize = 13.sp) }
            } },
            confirmButton = { TextButton({
                steps[idx] = a.copy(delayMs = delayTxt.toLongOrNull() ?: a.delayMs, text = text, threshold = th,
                    timeoutMs = (timeout.toLongOrNull() ?: 5L).coerceAtLeast(1) * 1000, stopOnFail = stop)
                edit = null }) { Text("Apply") } },
            dismissButton = { TextButton({ edit = null }) { Text("Cancel") } })
    }
}
