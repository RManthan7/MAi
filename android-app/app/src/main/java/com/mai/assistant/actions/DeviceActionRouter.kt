package com.mai.assistant.actions

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import android.view.KeyEvent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.mai.assistant.data.ActionOutcome
import java.io.File

/**
 * Safe, permission-gated Android Intent, Media, Accessibility & FileProvider executor.
 */
class DeviceActionRouter(private val context: Context) {
    private var torchEnabled = false

    fun isTorchOn(): Boolean = torchEnabled

    fun openDeepLinkSearch(platform: String, query: String): ActionOutcome {
        val cleanQuery = IntentParser.cleanPhrase(query)
        val url = IntentParser.buildDeepLinkUrl(platform, cleanQuery)
        val preferredPkg = when (platform) {
            "youtube" -> "com.google.android.youtube"
            "instagram" -> "com.instagram.android"
            "playstore" -> "com.android.vending"
            "maps" -> "com.google.android.apps.maps"
            "spotify" -> "com.spotify.music"
            else -> null
        }

        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (preferredPkg != null && context.packageManager.getLaunchIntentForPackage(preferredPkg) != null) {
                intent.setPackage(preferredPkg)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                // Fallback without forcing package if native app doesn't accept that URL pattern
                intent.setPackage(null)
                context.startActivity(intent)
            }
            val prettyPlatform = platform.replaceFirstChar { it.uppercase() }
            ActionOutcome(true, "Searching $prettyPlatform for '$cleanQuery'.")
        } catch (e: Exception) {
            ActionOutcome(false, "Could not open search link: ${e.message}")
        }
    }

    fun openAppByName(query: String): ActionOutcome {
        val q = IntentParser.cleanPhrase(query).lowercase()
        val knownPackages = mapOf(
            "youtube" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "chrome" to "com.android.chrome",
            "instagram" to "com.instagram.android",
            "telegram" to "org.telegram.messenger",
            "spotify" to "com.spotify.music",
            "maps" to "com.google.android.apps.maps",
            "play store" to "com.android.vending",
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
                return ActionOutcome(true, "Opened ${IntentParser.cleanPhrase(query)}.")
            }
        }

        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { info ->
            info.loadLabel(pm).toString().lowercase().contains(q)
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
            ActionOutcome(false, "Could not find installed app matching '${IntentParser.cleanPhrase(query)}'.")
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

    fun adjustVolume(mode: String): ActionOutcome {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when (mode.lowercase()) {
            "up" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                ActionOutcome(true, "Volume increased.")
            }
            "down" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ActionOutcome(true, "Volume decreased.")
            }
            "mute" -> {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                ActionOutcome(true, "Toggled mute.")
            }
            else -> ActionOutcome(false, "Unknown volume command.")
        }
    }

    fun dispatchMedia(action: String): ActionOutcome {
        val keyCode = when (action.lowercase()) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return ActionOutcome(false, "Unknown media action.")
        }
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return ActionOutcome(true, "Sent media command: $action.")
    }

    fun openSettingsPanel(panel: String): ActionOutcome {
        val action = when (panel.lowercase()) {
            "wifi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI else Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "hotspot" -> Settings.ACTION_WIRELESS_SETTINGS
            "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return try {
            context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionOutcome(true, "Opened $panel settings.")
        } catch (e: Exception) {
            ActionOutcome(false, "Could not open $panel settings: ${e.message}")
        }
    }

    fun runAccessibilityAction(cmd: MobileCommand): ActionOutcome {
        val svc = MaiAccessibilityService.instance
            ?: return ActionOutcome(
                false,
                "Enable optional 'MAi Control' in Settings → Accessibility first (tap Actions → Accessibility).",
            )
        return when (cmd) {
            is MobileCommand.UiNav -> svc.performNav(cmd.action)
            is MobileCommand.UiScroll -> svc.scroll(cmd.up)
            is MobileCommand.UiTapText -> svc.tapText(cmd.text)
            is MobileCommand.UiTypeText -> svc.typeIntoFocused(cmd.text)
            MobileCommand.UiReadScreen -> svc.summarizeScreen()
            else -> ActionOutcome(false, "Unsupported UI command.")
        }
    }

    fun setTimer(seconds: Int, label: String): ActionOutcome = try {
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

    fun setAlarm(hour: Int, minute: Int, label: String): ActionOutcome = try {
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

    fun readDeviceStatus(): ActionOutcome {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
        val totalGb = stat.totalBytes / (1024.0 * 1024.0 * 1024.0)

        return ActionOutcome(
            true,
            String.format(
                "Battery: %d%% (%s) • Storage free: %.1f / %.1f GB • Accessibility: %s",
                pct,
                if (charging) "Charging" else "Discharging",
                freeGb,
                totalGb,
                if (MaiAccessibilityService.isEnabled()) "ON" else "OFF",
            ),
        )
    }

    fun readClipboardText(): ActionOutcome = try {
        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cb.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        if (text.isEmpty()) ActionOutcome(false, "Clipboard is empty.") else ActionOutcome(true, text)
    } catch (e: Exception) {
        ActionOutcome(false, "Clipboard read failed: ${e.message}")
    }

    fun openLocalFile(path: String): ActionOutcome = try {
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        ActionOutcome(true, "Opened ${file.name}.")
    } catch (e: Exception) {
        ActionOutcome(false, "Could not open file: ${e.message}")
    }

    fun shareLocalFile(path: String): ActionOutcome = try {
        val file = File(path)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Share ${file.name}").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        ActionOutcome(true, "Opened share sheet for ${file.name}.")
    } catch (e: Exception) {
        ActionOutcome(false, "Share failed: ${e.message}")
    }
}
