package com.mai.assistant.actions

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import com.mai.assistant.data.ActionOutcome

/**
 * Safe, permission-gated Android Intent & Hardware executor.
 * Never performs destructive actions or alters system settings silently.
 */
class DeviceActionRouter(private val context: Context) {
    private var torchEnabled = false

    fun isTorchOn(): Boolean = torchEnabled

    fun openAppByName(query: String): ActionOutcome {
        val q = query.trim().lowercase()
        val knownPackages = mapOf(
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "chrome" to "com.android.chrome",
            "instagram" to "com.instagram.android",
            "telegram" to "org.telegram.messenger",
            "spotify" to "com.spotify.music",
            "maps" to "com.google.android.apps.maps",
            "calculator" to "com.miui.calculator",
            "notes" to "com.miui.notes",
            "settings" to "com.android.settings",
        )

        val pm = context.packageManager
        val directPkg = knownPackages.entries.find { q.contains(it.key) }?.value
        if (directPkg != null) {
            pm.getLaunchIntentForPackage(directPkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return ActionOutcome(true, "Opened ${query.trim()}.")
            }
        }

        // Dynamic scan of installed launcher apps
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString().lowercase()
            label.contains(q)
        }
        return if (match != null) {
            val launch = pm.getLaunchIntentForPackage(match.activityInfo.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(launch)
                ActionOutcome(true, "Opened ${match.loadLabel(pm)}.")
            } else {
                ActionOutcome(false, "Found ${match.loadLabel(pm)}, but it cannot be launched.")
            }
        } else {
            ActionOutcome(false, "Could not find installed app matching '$query'.")
        }
    }

    fun toggleFlashlight(forceState: Boolean? = null): ActionOutcome {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            val camId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionOutcome(false, "No flashlight hardware detected.")

            val next = forceState ?: !torchEnabled
            cm.setTorchMode(camId, next)
            torchEnabled = next
            ActionOutcome(true, if (next) "Flashlight ON." else "Flashlight OFF.")
        } catch (e: Exception) {
            ActionOutcome(false, "Flashlight error: ${e.message}")
        }
    }

    fun openSettingsPanel(panel: String): ActionOutcome {
        val action = when (panel.lowercase()) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Settings.Panel.ACTION_WIFI
            } else {
                Settings.ACTION_WIFI_SETTINGS
            }
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            ActionOutcome(true, "Opened $panel settings.")
        } catch (e: Exception) {
            ActionOutcome(false, "Could not open $panel settings: ${e.message}")
        }
    }

    fun setTimer(seconds: Int, label: String): ActionOutcome {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionOutcome(true, "Opened timer for ${seconds}s.")
        } catch (e: Exception) {
            ActionOutcome(false, "Could not start timer: ${e.message}")
        }
    }

    fun setAlarm(hour: Int, minute: Int, label: String): ActionOutcome {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hour)
                putExtra(AlarmClock.EXTRA_MINUTES, minute)
                putExtra(AlarmClock.EXTRA_MESSAGE, label)
                putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ActionOutcome(true, String.format("Opened alarm for %02d:%02d.", hour, minute))
        } catch (e: Exception) {
            ActionOutcome(false, "Could not set alarm: ${e.message}")
        }
    }

    fun readDeviceStatus(): ActionOutcome {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
        val totalGb = stat.totalBytes / (1024.0 * 1024.0 * 1024.0)

        val msg = String.format(
            "Battery: %d%% (%s) • Storage free: %.1f / %.1f GB",
            pct,
            if (charging) "Charging" else "Discharging",
            freeGb,
            totalGb,
        )
        return ActionOutcome(true, msg)
    }

    fun readClipboardText(): ActionOutcome {
        return try {
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
            if (text.isEmpty()) {
                ActionOutcome(false, "Clipboard is empty.")
            } else {
                ActionOutcome(true, text)
            }
        } catch (e: Exception) {
            ActionOutcome(false, "Clipboard read failed: ${e.message}")
        }
    }
}
