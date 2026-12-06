@file:OptIn(ExperimentalMaterial3Api::class)

package com.taskpilot.ai.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.taskpilot.ai.data.MacroEntity
import com.taskpilot.ai.data.ScheduleEntity
import com.taskpilot.ai.data.actions
import com.taskpilot.ai.engine.MacroEngine
import com.taskpilot.ai.engine.buildInsights
import com.taskpilot.ai.service.AutoAccessibilityService
import com.taskpilot.ai.service.FloatingPanelService
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TaskPilotTheme { App(tick) } }
    }
    override fun onResume() { super.onResume(); tick++ }
}

private val tabs = listOf("Macros" to Icons.Rounded.Bolt, "Schedule" to Icons.Rounded.Schedule,
    "AI Studio" to Icons.Rounded.AutoAwesome, "Insights" to Icons.Rounded.Insights)

@Composable
fun App(tick: Int, vm: MainVM = viewModel()) {
    var tab by remember { mutableIntStateOf(0) }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) }
    Scaffold(
        containerColor = Bg,
        bottomBar = {
            NavigationBar(containerColor = Surface1) {
                tabs.forEachIndexed { i, (label, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i },
                        icon = { Icon(icon, label) }, label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.White, selectedTextColor = Mint,
                            indicatorColor = Accent, unselectedIconColor = Muted, unselectedTextColor = Muted))
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).statusBarsPadding()) {
            Header()
            when (tab) { 0 -> Home(tick, vm); 1 -> Schedules(vm); 2 -> AiStudio(vm); else -> Insights(vm) }
        }
    }
}

@Composable
fun Header() = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(BrandGradient), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.TouchApp, null, tint = Color.White)
    }
    Spacer(Modifier.width(12.dp))
    Column {
        Text("TaskPilot AI", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Text("Record · Repeat · Learn", fontSize = 12.sp, color = Mint)
    }
}

@Composable
fun Card2(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Card(
    modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp),
    colors = CardDefaults.cardColors(containerColor = Surface1),
    border = BorderStroke(1.dp, Outline)) { Column(Modifier.padding(16.dp), content = content) }

@Composable
fun PermCard(title: String, sub: String, cta: String, onClick: () -> Unit) = Card2 {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Shield, null, tint = Color(0xFFFFB84D))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(sub, fontSize = 12.sp, color = Muted) }
        Button(onClick = onClick, shape = RoundedCornerShape(12.dp)) { Text(cta) }
    }
}

// ───────────────────────── Macros ─────────────────────────
@Composable
fun Home(tick: Int, vm: MainVM) {
    val ctx = LocalContext.current
    val macros by vm.macros.collectAsState()
    val run by MacroEngine.state.collectAsState()
    val a11y = remember(tick) { AutoAccessibilityService.instance != null }
    val overlay = remember(tick) { Settings.canDrawOverlays(ctx) }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!a11y) item { PermCard("Enable accessibility", "Needed to perform taps & swipes", "Open") {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } }
        if (!overlay) item { PermCard("Display over other apps", "Needed for the floating recorder", "Allow") {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))) } }
        if (Build.VERSION.SDK_INT < 30) item { PermCard("Image search needs Android 11+", "Taps, swipes and text clicks still work", "OK") {} }
        item {
            Button(
                onClick = { ctx.startForegroundService(Intent(ctx, FloatingPanelService::class.java)) },
                enabled = a11y && overlay, modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Color(0xFF062B1F))
            ) {
                Icon(Icons.Rounded.FiberManualRecord, null, tint = Danger); Spacer(Modifier.width(8.dp))
                Text("Open recorder panel", fontWeight = FontWeight.Bold)
            }
        }
        if (macros.isEmpty()) item {
            Card2 { Text("No macros yet", fontWeight = FontWeight.SemiBold)
                Text("Tap the recorder, perform your task once, press ■ to save. Or describe it in AI Studio.", color = Muted, fontSize = 13.sp) }
        }
        items(macros, key = { it.id }) { m -> MacroCard(m, run.macroId == m.id, run.step, run.total, vm) }
    }
}

@Composable
fun MacroCard(m: MacroEntity, running: Boolean, step: Int, total: Int, vm: MainVM) {
    var confirm by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    Card2 {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Surface2), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.TouchApp, null, tint = Mint)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("${m.actions().size} steps · ${m.runs} runs" + if (running) " · $step/$total" else "", fontSize = 12.sp, color = Muted)
            }
            if (running) FilledIconButton(onClick = { vm.stop() }, colors = IconButtonDefaults.filledIconButtonColors(containerColor = Danger)) {
                Icon(Icons.Rounded.Stop, "Stop") }
            else FilledIconButton(onClick = { vm.run(m.id) }) { Icon(Icons.Rounded.PlayArrow, "Run") }
        }
        if (running) LinearProgressIndicator(progress = { if (total == 0) 0f else step / total.toFloat() },
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp), color = Mint, trackColor = Surface2)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Loops", fontSize = 12.sp, color = Muted)
            IconButton(onClick = { vm.setLoops(m, m.loops - 1) }) { Icon(Icons.Rounded.Remove, null, tint = Muted) }
            Text(if (m.loops == 0) "∞" else m.loops.toString(), fontWeight = FontWeight.Bold)
            IconButton(onClick = { vm.setLoops(m, m.loops + 1) }) { Icon(Icons.Rounded.Add, null, tint = Muted) }
            Spacer(Modifier.weight(1f))
            FilterChip(selected = m.adaptive, onClick = { vm.toggleAdaptive(m) },
                label = { Text("Self-learning", fontSize = 11.sp) },
                leadingIcon = { Icon(Icons.Rounded.Psychology, null, Modifier.size(16.dp)) })
            IconButton(onClick = { editing = true }) { Icon(Icons.Rounded.Edit, "Edit steps", tint = Muted) }
            IconButton(onClick = { vm.duplicate(m) }) { Icon(Icons.Rounded.ContentCopy, "Duplicate", tint = Muted) }
            IconButton(onClick = { confirm = true }) { Icon(Icons.Rounded.Delete, "Delete", tint = Danger) }
        }
    }
    if (editing) StepEditorDialog(m, { editing = false }) { vm.saveActions(m, it); editing = false }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Delete “${m.name}”?") }, text = { Text("Its schedules will be removed too.") },
        confirmButton = { TextButton({ vm.delete(m); confirm = false }) { Text("Delete", color = Danger) } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
}

// ───────────────────────── Schedule ─────────────────────────
private val fmt = SimpleDateFormat("EEE, d MMM yyyy · hh:mm a", Locale.getDefault())

@Composable
fun Schedules(vm: MainVM) {
    val macros by vm.macros.collectAsState()
    val schedules by vm.schedules.collectAsState()
    var dialog by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(contentPadding = PaddingValues(16.dp, 16.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (schedules.isEmpty()) item { Card2 { Text("Nothing scheduled", fontWeight = FontWeight.SemiBold)
                Text("Pick a macro and a date & time. It will run automatically, once, daily or weekly.", color = Muted, fontSize = 13.sp) } }
            items(schedules, key = { it.id }) { s ->
                Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(macros.firstOrNull { it.id == s.macroId }?.name ?: "Deleted macro", fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(fmt.format(Date(s.triggerAt)), fontSize = 12.sp, color = Mint)
                        Text(when (s.repeat) { "DAILY" -> "Repeats daily"; "WEEKLY" -> "Repeats weekly"; else -> "Runs once" }, fontSize = 12.sp, color = Muted)
                    }
                    Switch(checked = s.enabled, onCheckedChange = { vm.toggleSchedule(s) })
                    IconButton(onClick = { vm.deleteSchedule(s) }) { Icon(Icons.Rounded.Delete, null, tint = Danger) }
                } }
            }
        }
        ExtendedFloatingActionButton(onClick = { dialog = true }, containerColor = Accent, contentColor = Color.White,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp)) {
            Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("New schedule")
        }
    }
    if (dialog) AddScheduleDialog(macros, { dialog = false }) { id, at, rep -> vm.addSchedule(id, at, rep); dialog = false }
}

@Composable
fun AddScheduleDialog(macros: List<MacroEntity>, onDismiss: () -> Unit, onSave: (Long, Long, String) -> Unit) {
    var sel by remember { mutableStateOf(macros.firstOrNull()?.id) }
    val date = rememberDatePickerState(initialSelectedDateMillis = System.currentTimeMillis())
    val time = rememberTimePickerState(is24Hour = false)
    var repeat by remember { mutableStateOf("NONE") }
    var showDate by remember { mutableStateOf(false) }
    val dateText = date.selectedDateMillis?.let {
        SimpleDateFormat("d MMM yyyy", Locale.getDefault()).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(it)) } ?: "Pick date"

    AlertDialog(onDismissRequest = onDismiss, containerColor = Surface1, title = { Text("New schedule") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (macros.isEmpty()) Text("Create a macro first.", color = Muted)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(macros) { m -> FilterChip(selected = sel == m.id, onClick = { sel = m.id }, label = { Text(m.name, maxLines = 1) }) } }
                OutlinedButton(onClick = { showDate = true }) { Icon(Icons.Rounded.CalendarMonth, null); Spacer(Modifier.width(8.dp)); Text(dateText) }
                TimePicker(state = time)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("NONE" to "Once", "DAILY" to "Daily", "WEEKLY" to "Weekly").forEach { (k, l) ->
                        FilterChip(selected = repeat == k, onClick = { repeat = k }, label = { Text(l) }) } }
            }
        },
        confirmButton = { TextButton(enabled = sel != null, onClick = {
            val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = date.selectedDateMillis ?: System.currentTimeMillis() }
            val c = Calendar.getInstance().apply {
                set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH), time.hour, time.minute, 0)
                set(Calendar.MILLISECOND, 0) }
            if (c.timeInMillis <= System.currentTimeMillis() && repeat != "NONE") c.add(Calendar.DAY_OF_YEAR, if (repeat == "WEEKLY") 7 else 1)
            onSave(sel!!, c.timeInMillis, repeat)
        }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } })

    if (showDate) DatePickerDialog(onDismissRequest = { showDate = false },
        confirmButton = { TextButton({ showDate = false }) { Text("OK") } }) { DatePicker(state = date) }
}

// ───────────────────────── AI Studio ─────────────────────────
@Composable
fun AiStudio(vm: MainVM) {
    val busy by vm.aiBusy.collectAsState()
    val msg by vm.aiMsg.collectAsState()
    var prompt by remember { mutableStateOf("") }
    var key by remember { mutableStateOf(vm.apiKey) }
    var model by remember { mutableStateOf(vm.model) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card2 {
            Text("Describe a task", fontWeight = FontWeight.SemiBold)
            Text("AI turns plain English into a ready-to-run macro.", fontSize = 12.sp, color = Muted)
            OutlinedTextField(prompt, { prompt = it }, Modifier.fillMaxWidth().padding(top = 10.dp), minLines = 3,
                placeholder = { Text("Open Chrome, tap Search, wait 2 seconds, swipe up three times") })
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                items(listOf("Scroll feed down every 5 s", "Open YouTube, tap Subscriptions", "Tap Accept every 3 s")) {
                    AssistChip(onClick = { prompt = it }, label = { Text(it, fontSize = 11.sp) }) } }
            Button(onClick = { vm.apiKey = key; vm.model = model; vm.generate(prompt) },
                enabled = !busy && prompt.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(50.dp),
                shape = RoundedCornerShape(14.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                else { Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("Generate macro") }
            }
            if (msg.isNotBlank()) Text(msg, Modifier.padding(top = 8.dp), color = if (msg.startsWith("Created")) Mint else Danger, fontSize = 13.sp)
        }
        Card2 {
            Text("AI connection", fontWeight = FontWeight.SemiBold)
            Text("Your key is stored only on this device and used only for generation requests.", fontSize = 12.sp, color = Muted)
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().padding(top = 10.dp), singleLine = true,
                label = { Text("Anthropic API key") }, visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            OutlinedTextField(model, { model = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Model") })
        }
        Card2 {
            Text("On-device learning", fontWeight = FontWeight.SemiBold)
            Text("Every macro has a Self-learning switch. After repeated clean runs it shortens waits; after a failure it lengthens them. This runs fully offline.", fontSize = 12.sp, color = Muted)
        }
    }
}

// ───────────────────────── Insights ─────────────────────────
@Composable
fun Insights(vm: MainVM) {
    val macros by vm.macros.collectAsState()
    val logs by vm.logs.collectAsState()
    val insights = remember(macros, logs) { buildInsights(macros, logs) }
    val rate = if (logs.isEmpty()) 0 else logs.count { it.success } * 100 / logs.size
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Total runs", logs.size.toString(), Modifier.weight(1f))
            Stat("Success", "$rate%", Modifier.weight(1f))
            Stat("Macros", macros.size.toString(), Modifier.weight(1f))
        } }
        item { Text("Smart suggestions", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp)) }
        if (insights.isEmpty()) item { Card2 { Text("Still learning your habits…", color = Muted) ; Text("Run macros a few times and patterns will appear here.", fontSize = 12.sp, color = Muted) } }
        items(insights) { i ->
            Card2 { Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Lightbulb, null, tint = Mint); Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Text(i.title, fontWeight = FontWeight.SemiBold); Text(i.detail, fontSize = 12.sp, color = Muted) }
                if (i.hour != null && i.macroId != null) TextButton({ vm.scheduleDaily(i.macroId, i.hour) }) { Text("Schedule") }
            } }
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier) = Card(modifier, shape = RoundedCornerShape(18.dp),
    colors = CardDefaults.cardColors(containerColor = Surface1), border = BorderStroke(1.dp, Outline)) {
    Column(Modifier.padding(14.dp)) { Text(value, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Mint); Text(label, fontSize = 11.sp, color = Muted) }
}
