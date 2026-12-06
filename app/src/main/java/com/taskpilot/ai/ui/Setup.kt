@file:OptIn(ExperimentalMaterial3Api::class)

package com.taskpilot.ai.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.taskpilot.ai.engine.Privileges

private fun Context.open(i: Intent) = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    .onFailure { Toast.makeText(this, "Couldn’t open that screen on this phone", Toast.LENGTH_SHORT).show() }

private fun Context.pkgUri() = Uri.parse("package:$packageName")

/** Number of the 5 standard permissions that are already granted. */
fun readyCount(ctx: Context): Int = listOf(
    Privileges.accessibilityOk(), Privileges.overlayOk(ctx), Privileges.notificationsOk(ctx),
    Privileges.exactAlarmsOk(ctx), Privileges.batteryOk(ctx)).count { it }

@Composable
fun SetupDialog(tick: Int, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var bump by remember { mutableIntStateOf(0) }
    val t = tick + bump
    val a11y = remember(t) { Privileges.accessibilityOk() }
    val overlay = remember(t) { Privileges.overlayOk(ctx) }
    val notif = remember(t) { Privileges.notificationsOk(ctx) }
    val alarms = remember(t) { Privileges.exactAlarmsOk(ctx) }
    val battery = remember(t) { Privileges.batteryOk(ctx) }
    val secure = remember(t) { Privileges.hasSecureSettings(ctx) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bump++ }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Bg) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Setup & permissions", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text("${listOf(a11y, overlay, notif, alarms, battery).count { it }} of 5 ready", fontSize = 12.sp, color = Mint)
                    }
                    Button(onDismiss, shape = RoundedCornerShape(12.dp)) { Text("Done") }
                }

                SetupRow("Accessibility service", "Lets TaskPilot tap, swipe and type for you", a11y, "Open") {
                    ctx.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                if (!a11y) Card2 {
                    Text("Greyed out or “restricted setting”?", fontWeight = FontWeight.SemiBold)
                    Text("Android blocks Accessibility for apps installed from a file. Open App info → ⋮ (top right) → Allow restricted settings, then come back and enable the service. Or use the elevated access option below.",
                        fontSize = 12.sp, color = Muted)
                    OutlinedButton({ ctx.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, ctx.pkgUri())) },
                        Modifier.padding(top = 8.dp), shape = RoundedCornerShape(12.dp)) { Text("Open App info") }
                }
                SetupRow("Display over other apps", "Needed for the floating window", overlay, "Allow") {
                    ctx.open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, ctx.pkgUri())) }
                SetupRow("Notifications", "Keeps the floating window alive and shows a Stop button", notif, "Allow") {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else ctx.open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }
                if (Build.VERSION.SDK_INT >= 31)
                    SetupRow("Alarms & reminders", "Exact start time for scheduled macros", alarms, "Allow") {
                        ctx.open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, ctx.pkgUri())) }
                SetupRow("Unrestricted battery", "Stops Android from killing scheduled runs", battery, "Allow") {
                    ctx.open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, ctx.pkgUri())) }

                Card2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AdminPanelSettings, null, tint = Mint); Spacer(Modifier.width(10.dp))
                        Text("Elevated access (optional)", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        StatusDot(secure)
                    }
                    Text("Android doesn’t let an app give itself admin rights, but you can grant TaskPilot one extra permission, once, from a computer. After that it can switch its own accessibility service on (no restricted-setting block) and turns it back on before a scheduled run if Android disabled it.",
                        fontSize = 12.sp, color = Muted, modifier = Modifier.padding(top = 8.dp))
                    Text("1. Settings → About phone → tap Build number 7×\n2. Developer options → enable USB debugging\n3. Connect to a computer with adb and run:",
                        fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                    Text(Privileges.ADB_CMD, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = Mint,
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().background(Surface2, RoundedCornerShape(10.dp)).padding(10.dp))
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({
                            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                                .setPrimaryClip(ClipData.newPlainText("adb", Privileges.ADB_CMD))
                            Toast.makeText(ctx, "Command copied", Toast.LENGTH_SHORT).show()
                        }, shape = RoundedCornerShape(12.dp)) { Text("Copy command") }
                        Button({
                            val ok = Privileges.enableAccessibility(ctx)
                            Toast.makeText(ctx, if (ok) "Accessibility enabled" else "Failed — run the adb command first", Toast.LENGTH_SHORT).show()
                            bump++
                        }, enabled = secure, shape = RoundedCornerShape(12.dp)) { Text("Enable now") }
                    }
                }
                Card2 {
                    Text("Installing the APK", fontWeight = FontWeight.SemiBold)
                    Text("If Android asks for permission to install: Settings → Apps → Special access → Install unknown apps → allow your browser or file manager. Play Protect may warn about an unknown app; choose “Install anyway”.",
                        fontSize = 12.sp, color = Muted)
                }
            }
        }
    }
}

@Composable
private fun StatusDot(ok: Boolean) = Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null,
    tint = if (ok) Mint else Color(0xFFFFB84D))

@Composable
private fun SetupRow(title: String, sub: String, ok: Boolean, cta: String, onClick: () -> Unit) = Card2 {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(ok); Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); Text(sub, fontSize = 12.sp, color = Muted) }
        if (!ok) Button(onClick, shape = RoundedCornerShape(12.dp)) { Text(cta) }
    }
}
