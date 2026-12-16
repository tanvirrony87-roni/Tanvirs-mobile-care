package com.example.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.content.ContextCompat

data class DevicePermissionSummary(
    val cameraGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val locationGranted: Boolean = false,
    val safFolderAuthorized: Boolean = false
)

data class HardwareCapabilitySummary(
    val hasCamera: Boolean = false,
    val hasFrontCamera: Boolean = false,
    val hasMicrophone: Boolean = false,
    val hasWifi: Boolean = false,
    val hasBluetooth: Boolean = false,
    val hasNfc: Boolean = false,
    val hasFingerprint: Boolean = false,
    val sensorCount: Int = 0
)

data class BatteryTelemetryState(
    val levelPercent: Int? = null,
    val isCharging: Boolean = false,
    val chargeSource: String = "-",
    val healthLabel: String = "-",
    val temperatureCelsius: Float? = null,
    val voltageMv: Int? = null,
    val technology: String = "-",
    val isPowerSaveMode: Boolean = false,
    val thermalStatusLabel: String = "OS Restricted"
)

data class DeviceDiagnosticState(
    val manufacturer: String = Build.MANUFACTURER,
    val model: String = Build.MODEL,
    val brand: String = Build.BRAND,
    val androidVersion: String = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
    val abiList: String = Build.SUPPORTED_ABIS.joinToString(", "),
    val screenResolution: String = "-",
    val orientationLabel: String = "-",
    val totalStorageBytes: Long = 0L,
    val availableStorageBytes: Long = 0L,
    val totalRamBytes: Long = 0L,
    val availableRamBytes: Long = 0L,
    val isLowRam: Boolean = false,
    val battery: BatteryTelemetryState = BatteryTelemetryState(),
    val permissions: DevicePermissionSummary = DevicePermissionSummary(),
    val hardware: HardwareCapabilitySummary = HardwareCapabilitySummary(),
    val lastRefreshedEpochMs: Long = 0L
)

object DeviceDiagnosticEngine {
    fun collectDeviceState(context: Context, safAuthorized: Boolean): DeviceDiagnosticState {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val screenRes = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            "${bounds.width()} x ${bounds.height()} px"
        } else {
            val dm: DisplayMetrics = context.resources.displayMetrics
            "${dm.widthPixels} x ${dm.heightPixels} px"
        }

        val orientation = when (context.resources.configuration.orientation) {
            Configuration.ORIENTATION_PORTRAIT -> "Portrait"
            Configuration.ORIENTATION_LANDSCAPE -> "Landscape"
            else -> "Undefined"
        }

        val statFs = StatFs(Environment.getDataDirectory().path)
        val totalStorage = statFs.totalBytes
        val availableStorage = statFs.availableBytes

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val battery = collectBatteryTelemetry(context)
        val perms = checkPermissions(context, safAuthorized)
        val hw = checkHardware(context)

        return DeviceDiagnosticState(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            model = Build.MODEL,
            brand = Build.BRAND,
            androidVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            abiList = Build.SUPPORTED_ABIS.joinToString(", "),
            screenResolution = screenRes,
            orientationLabel = orientation,
            totalStorageBytes = totalStorage,
            availableStorageBytes = availableStorage,
            totalRamBytes = memInfo.totalMem,
            availableRamBytes = memInfo.availMem,
            isLowRam = memInfo.lowMemory,
            battery = battery,
            permissions = perms,
            hardware = hw,
            lastRefreshedEpochMs = System.currentTimeMillis()
        )
    }

    fun collectBatteryTelemetry(context: Context): BatteryTelemetryState {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager

        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pctFromIntent = if (level >= 0 && scale > 0) (level * 100) / scale else null
        val pctFromManager = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..100 }
        val finalLevel = pctFromIntent ?: pctFromManager

        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chargeSource = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "AC Charger"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "Wireless"
            else -> if (isCharging) "Charging" else "On Battery"
        }

        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over Voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unavailable"
        }

        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        val tempC = if (tempTenths > 0) tempTenths / 10f else null
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)?.takeIf { it > 0 }
        val tech = intent?.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY).orEmpty().ifBlank { "Unavailable" }

        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            when (pm.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> "Normal"
                PowerManager.THERMAL_STATUS_LIGHT -> "Light Warmth"
                PowerManager.THERMAL_STATUS_MODERATE -> "Moderate Heat"
                PowerManager.THERMAL_STATUS_SEVERE -> "Severe Heat"
                PowerManager.THERMAL_STATUS_CRITICAL -> "Critical Heat"
                else -> "Elevated"
            }
        } else {
            "API 29+ Only"
        }

        return BatteryTelemetryState(
            levelPercent = finalLevel,
            isCharging = isCharging,
            chargeSource = chargeSource,
            healthLabel = health,
            temperatureCelsius = tempC,
            voltageMv = voltage,
            technology = tech,
            isPowerSaveMode = pm?.isPowerSaveMode == true,
            thermalStatusLabel = thermal
        )
    }

    fun checkPermissions(context: Context, safAuthorized: Boolean): DevicePermissionSummary {
        fun granted(perm: String) =
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        return DevicePermissionSummary(
            cameraGranted = granted(Manifest.permission.CAMERA),
            microphoneGranted = granted(Manifest.permission.RECORD_AUDIO),
            locationGranted = granted(Manifest.permission.ACCESS_COARSE_LOCATION),
            safFolderAuthorized = safAuthorized
        )
    }

    fun checkHardware(context: Context): HardwareCapabilitySummary {
        val pm = context.packageManager
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensorCount = sm?.getSensorList(Sensor.TYPE_ALL)?.size ?: 0
        return HardwareCapabilitySummary(
            hasCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY),
            hasFrontCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT),
            hasMicrophone = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE),
            hasWifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI),
            hasBluetooth = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH),
            hasNfc = pm.hasSystemFeature(PackageManager.FEATURE_NFC),
            hasFingerprint = pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT),
            sensorCount = sensorCount
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.1f KB", bytes / kb)
            else -> "$bytes B"
        }
    }
}
