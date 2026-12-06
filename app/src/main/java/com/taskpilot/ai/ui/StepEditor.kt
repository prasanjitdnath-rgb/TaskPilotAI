@file:OptIn(ExperimentalMaterial3Api::class)

package com.taskpilot.ai.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.taskpilot.ai.data.*
import com.taskpilot.ai.engine.PickBus
import com.taskpilot.ai.engine.PickResult
import com.taskpilot.ai.engine.TemplateStore
import kotlinx.coroutines.flow.filterIsInstance
import kotlin.math.hypot

private fun summary(a: MacroAction) = when (a.type) {
    ActionType.TAP -> "Tap at (${a.x.toInt()}, ${a.y.toInt()})"
    ActionType.LONG_PRESS -> "Long press at (${a.x.toInt()}, ${a.y.toInt()})"
    ActionType.SWIPE -> "Swipe (${a.x.toInt()}, ${a.y.toInt()}) → (${a.x2.toInt()}, ${a.y2.toInt()})"
    ActionType.DELAY -> "Wait"
    ActionType.CLICK_TEXT -> "Click text “${a.text}”"
    ActionType.BACK -> "Back"
    ActionType.HOME -> "Home"
    ActionType.OPEN_APP -> "Open ${a.text}"
    ActionType.IMAGE_CLICK -> "Search image (${(a.threshold * 100).toInt()}%)" + if (a.text.isNotEmpty()) " → type “${a.text}”" else ""
    ActionType.TYPE_TEXT -> "Type “${a.text}”"
}

private fun detail(a: MacroAction): String {
    val v = when {
        !a.verify -> "verify off"
        a.type == ActionType.IMAGE_CLICK -> "verified"
        a.anchor.isNotEmpty() -> "verified · screen check"
        a.pkg.isNotEmpty() -> "verified · app check"
        else -> "verify on"
    }
    return "wait ${a.delayMs} ms · $v" + if (a.stopOnFail) " · stops on fail" else ""
}

@Composable
fun StepEditorDialog(macro: MacroEntity, onDismiss: () -> Unit, onSave: (String, List<MacroAction>) -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(macro.name) }
    val steps = remember { mutableStateListOf<MacroAction>().apply { addAll(macro.actions()) } }
    var edit by remember { mutableStateOf<Int?>(null) }

    // an image captured from the floating window becomes a new "Search image" step
    LaunchedEffect(Unit) {
        PickBus.result.filterIsInstance<PickResult.Image>().collect { r ->
            steps += MacroAction(ActionType.IMAGE_CLICK, delayMs = 500, template = r.template)
            edit = steps.lastIndex
            PickBus.result.value = null
        }
    }

    fun add(a: MacroAction) { steps += a; edit = steps.lastIndex }
    val dm = ctx.resources.displayMetrics
    val cx = dm.widthPixels / 2f; val cy = dm.heightPixels / 2f

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Rounded.Close, null) }
                    Text("Edit macro", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Button(onClick = { onSave(name.trim().ifEmpty { macro.name }, steps.toList()) }, shape = RoundedCornerShape(12.dp)) { Text("Save") }
                }
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    singleLine = true, label = { Text("Macro name") },
                    leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = Muted) })
                Spacer(Modifier.height(10.dp))
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(steps) { i, a ->
                        Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
                            if (a.type == ActionType.IMAGE_CLICK) {
                                val bmp = remember(a.template) { TemplateStore.load(ctx, a.template)?.asImageBitmap() }
                                Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Surface2)) {
                                    if (bmp != null) Image(bmp, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
                                Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text("${i + 1}. ${summary(a)}", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(detail(a), fontSize = 11.sp, color = Muted)
                            }
                            IconButton({ if (i > 0) { val t = steps[i]; steps[i] = steps[i - 1]; steps[i - 1] = t } }) { Icon(Icons.Rounded.KeyboardArrowUp, null, tint = Muted) }
                            IconButton({ if (i < steps.lastIndex) { val t = steps[i]; steps[i] = steps[i + 1]; steps[i + 1] = t } }) { Icon(Icons.Rounded.KeyboardArrowDown, null, tint = Muted) }
                            IconButton({ edit = i }) { Icon(Icons.Rounded.Edit, null, tint = Mint) }
                            IconButton({ steps.removeAt(i) }) { Icon(Icons.Rounded.Delete, null, tint = Danger) }
                        } }
                    }
                }
                Text("Add step", Modifier.padding(start = 16.dp, top = 8.dp), fontSize = 12.sp, color = Muted)
                LazyRow(contentPadding = PaddingValues(16.dp, 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { AssistChip({ add(MacroAction(ActionType.TAP, cx, cy)) }, { Text("+ Tap") }, leadingIcon = { Icon(Icons.Rounded.TouchApp, null, Modifier.size(16.dp)) }) }
                    item { AssistChip({ add(MacroAction(ActionType.LONG_PRESS, cx, cy, durationMs = 800)) }, { Text("+ Long press") }) }
                    item { AssistChip({ add(MacroAction(ActionType.SWIPE, cx, cy * 1.4f, cx, cy * 0.6f, durationMs = 350)) }, { Text("+ Swipe") }, leadingIcon = { Icon(Icons.Rounded.SwipeUp, null, Modifier.size(16.dp)) }) }
                    item { AssistChip({ ctx.openFloating(mode = "capture") }, { Text("+ Search image") }, leadingIcon = { Icon(Icons.Rounded.Image, null, Modifier.size(16.dp)) }) }
                    item { AssistChip({ add(MacroAction(ActionType.CLICK_TEXT, text = "OK")) }, { Text("+ Click text") }) }
                    item { AssistChip({ add(MacroAction(ActionType.TYPE_TEXT, text = "Hello")) }, { Text("+ Type text") }, leadingIcon = { Icon(Icons.Rounded.Keyboard, null, Modifier.size(16.dp)) }) }
                    item { AssistChip({ add(MacroAction(ActionType.DELAY, delayMs = 1000)) }, { Text("+ Wait") }) }
                    item { AssistChip({ steps += MacroAction(ActionType.BACK) }, { Text("+ Back") }) }
                    item { AssistChip({ steps += MacroAction(ActionType.HOME) }, { Text("+ Home") }) }
                    item { AssistChip({
                        // drop accidental double taps (same spot, <300 ms apart)
                        val out = mutableListOf<MacroAction>()
                        for (a in steps) {
                            val p = out.lastOrNull()
                            val dup = p != null && p.type == ActionType.TAP && a.type == ActionType.TAP &&
                                a.delayMs < 300 && hypot(a.x - p.x, a.y - p.y) < 24f
                            if (!dup) out += a
                        }
                        val removed = steps.size - out.size
                        steps.clear(); steps.addAll(out)
                        android.widget.Toast.makeText(ctx, if (removed == 0) "No duplicates found" else "Removed $removed duplicate step(s)", android.widget.Toast.LENGTH_SHORT).show()
                    }, { Text("Clean duplicates") }, leadingIcon = { Icon(Icons.Rounded.AutoFixHigh, null, Modifier.size(16.dp)) }) }
                }
            }
        }
    }

    edit?.let { idx -> if (idx in steps.indices) StepDialog(steps[idx], { edit = null }) { steps[idx] = it; edit = null } }
}

@Composable
private fun StepDialog(a: MacroAction, onDismiss: () -> Unit, onApply: (MacroAction) -> Unit) {
    val ctx = LocalContext.current
    var delayT by remember(a) { mutableStateOf(a.delayMs.toString()) }
    var xT by remember(a) { mutableStateOf(a.x.toInt().toString()) }
    var yT by remember(a) { mutableStateOf(a.y.toInt().toString()) }
    var x2T by remember(a) { mutableStateOf(a.x2.toInt().toString()) }
    var y2T by remember(a) { mutableStateOf(a.y2.toInt().toString()) }
    var durT by remember(a) { mutableStateOf(a.durationMs.toString()) }
    var text by remember(a) { mutableStateOf(a.text) }
    var th by remember(a) { mutableFloatStateOf(a.threshold.coerceIn(0.5f, 1f)) }
    var timeout by remember(a) { mutableStateOf((a.timeoutMs / 1000).toString()) }
    var verify by remember(a) { mutableStateOf(a.verify) }
    var stop by remember(a) { mutableStateOf(a.stopOnFail) }

    // coordinates chosen directly on the screen via the floating picker
    LaunchedEffect(a) {
        PickBus.result.filterIsInstance<PickResult.Point>().collect { r ->
            if (r.field == 2) { x2T = r.x.toInt().toString(); y2T = r.y.toInt().toString() }
            else { xT = r.x.toInt().toString(); yT = r.y.toInt().toString() }
            PickBus.result.value = null
        }
    }

    val t = a.type
    val hasPoint = t == ActionType.TAP || t == ActionType.LONG_PRESS || t == ActionType.SWIPE
    val numeric = KeyboardOptions(keyboardType = KeyboardType.Number)
    fun digits(s: String) = s.filter(Char::isDigit).take(5)

    AlertDialog(onDismissRequest = onDismiss, containerColor = Surface1, title = { Text(summary(a), fontSize = 16.sp) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (t == ActionType.IMAGE_CLICK) {
                val bmp = remember(a.template) { TemplateStore.load(ctx, a.template)?.asImageBitmap() }
                if (bmp != null) Box(Modifier.fillMaxWidth().height(90.dp).clip(RoundedCornerShape(12.dp)).background(Surface2), contentAlignment = Alignment.Center) {
                    Image(bmp, null, Modifier.padding(6.dp), contentScale = ContentScale.Fit) }
                Text("Searches the whole screen, so no coordinates are needed.", fontSize = 12.sp, color = Muted)
            }
            if (hasPoint) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(xT, { xT = digits(it) }, Modifier.weight(1f), label = { Text(if (t == ActionType.SWIPE) "Start X" else "X") }, singleLine = true, keyboardOptions = numeric)
                    OutlinedTextField(yT, { yT = digits(it) }, Modifier.weight(1f), label = { Text(if (t == ActionType.SWIPE) "Start Y" else "Y") }, singleLine = true, keyboardOptions = numeric)
                }
                OutlinedButton({ ctx.openFloating(pick = 1) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                    Text(if (t == ActionType.SWIPE) "Pick start on screen" else "Pick on screen") }
            }
            if (t == ActionType.SWIPE) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(x2T, { x2T = digits(it) }, Modifier.weight(1f), label = { Text("End X") }, singleLine = true, keyboardOptions = numeric)
                    OutlinedTextField(y2T, { y2T = digits(it) }, Modifier.weight(1f), label = { Text("End Y") }, singleLine = true, keyboardOptions = numeric)
                }
                OutlinedButton({ ctx.openFloating(pick = 2) }, shape = RoundedCornerShape(12.dp)) {
                    Icon(Icons.Rounded.MyLocation, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Pick end on screen") }
            }
            if (t == ActionType.SWIPE || t == ActionType.LONG_PRESS)
                OutlinedTextField(durT, { durT = digits(it) }, label = { Text(if (t == ActionType.SWIPE) "Swipe duration (ms)" else "Hold time (ms)") }, singleLine = true, keyboardOptions = numeric)
            if (t == ActionType.IMAGE_CLICK || t == ActionType.TYPE_TEXT || t == ActionType.CLICK_TEXT || t == ActionType.OPEN_APP)
                OutlinedTextField(text, { text = it }, label = { Text(when (t) {
                    ActionType.IMAGE_CLICK -> "Text to type after clicking (optional)"
                    ActionType.TYPE_TEXT -> "Text to enter"
                    ActionType.CLICK_TEXT -> "Visible label to click"
                    else -> "Package name" }) })
            if (t == ActionType.IMAGE_CLICK || (hasPoint && a.anchor.isNotEmpty())) {
                Text((if (t == ActionType.IMAGE_CLICK) "Image match" else "Screen check") + ": ${(th * 100).toInt()}%", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Slider(th, { th = it }, valueRange = 0.5f..1f)
                Text(if (t == ActionType.IMAGE_CLICK) "60–80% works for most screens. Higher = fewer false clicks but may miss; lower = finds more but riskier."
                else "How closely the area around the tap must look like it did when recorded.", fontSize = 11.sp, color = Muted)
            }
            if (t == ActionType.IMAGE_CLICK || t == ActionType.CLICK_TEXT || hasPoint)
                OutlinedTextField(timeout, { timeout = digits(it) }, label = { Text(if (hasPoint) "Wait for verification up to (seconds)" else "Keep searching for (seconds)") }, singleLine = true, keyboardOptions = numeric)
            OutlinedTextField(delayT, { delayT = digits(it) }, label = { Text("Wait before this step (ms)") }, singleLine = true, keyboardOptions = numeric)
            if (t != ActionType.DELAY && t != ActionType.BACK && t != ActionType.HOME && t != ActionType.OPEN_APP) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(verify, { verify = it }); Spacer(Modifier.width(8.dp))
                    Column { Text("Smart verification", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(when (t) {
                            ActionType.IMAGE_CLICK -> "Match must hold for a second before clicking"
                            ActionType.CLICK_TEXT -> "Only visible, enabled elements; exact text first"
                            ActionType.TYPE_TEXT -> "Confirms the text really landed in the field"
                            else -> "Right app on screen + target looks as recorded" }, fontSize = 11.sp, color = Muted) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(stop, { stop = it }); Spacer(Modifier.width(8.dp)); Text("Stop macro if this step fails", fontSize = 13.sp) }
        } },
        confirmButton = { TextButton({
            onApply(a.copy(
                delayMs = delayT.toLongOrNull() ?: a.delayMs,
                x = xT.toFloatOrNull() ?: a.x, y = yT.toFloatOrNull() ?: a.y,
                x2 = x2T.toFloatOrNull() ?: a.x2, y2 = y2T.toFloatOrNull() ?: a.y2,
                durationMs = durT.toLongOrNull() ?: a.durationMs,
                text = text, threshold = th,
                timeoutMs = (timeout.toLongOrNull() ?: 5L).coerceAtLeast(1) * 1000,
                verify = verify, stopOnFail = stop))
        }) { Text("Apply") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })
}
