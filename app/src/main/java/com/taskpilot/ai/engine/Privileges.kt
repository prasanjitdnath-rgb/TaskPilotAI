package com.taskpilot.ai.engine

import android.Manifest
import android.app.AlarmManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.taskpilot.ai.service.AutoAccessibilityService

/** Android never lets an app grant itself admin rights. This covers everything it *can* check or ask for. */
object Privileges {
    const val ADB_CMD = "adb shell pm grant com.taskpilot.ai android.permission.WRITE_SECURE_SETTINGS"

    fun hasSecureSettings(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Turns the accessibility service on by itself (needs the one-time ADB grant). Bypasses "restricted setting". */
    fun enableAccessibility(ctx: Context): Boolean = runCatching {
        val id = ComponentName(ctx, AutoAccessibilityService::class.java).flattenToString()
        val cr = ctx.contentResolver
        val cur = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        if (!cur.split(':').contains(id))
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (cur.isEmpty()) id else "$cur:$id")
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    }.getOrDefault(false)

    fun overlayOk(ctx: Context) = Settings.canDrawOverlays(ctx)
    fun accessibilityOk() = AutoAccessibilityService.instance != null
    fun notificationsOk(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    fun exactAlarmsOk(ctx: Context) =
        Build.VERSION.SDK_INT < 31 || ctx.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    fun batteryOk(ctx: Context) =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
}
