package com.example.diagnostics

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

object SystemIntents {
    fun openWifiSettings(context: Context): Boolean =
        launchIntent(context, Intent(Settings.ACTION_WIFI_SETTINGS))
            || launchIntent(context, Intent(Settings.ACTION_SETTINGS))

    fun openNetworkSettings(context: Context): Boolean =
        launchIntent(context, Intent(Settings.ACTION_WIRELESS_SETTINGS))
            || launchIntent(context, Intent(Settings.ACTION_SETTINGS))

    fun openAppDetailsSettings(context: Context): Boolean =
        launchIntent(
            context,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
        ) || launchIntent(context, Intent(Settings.ACTION_SETTINGS))

    fun openPrivacySettings(context: Context): Boolean =
        launchIntent(context, Intent(Settings.ACTION_PRIVACY_SETTINGS))
            || openAppDetailsSettings(context)

    fun openBatterySettings(context: Context): Boolean =
        launchIntent(context, Intent(Intent.ACTION_POWER_USAGE_SUMMARY))
            || launchIntent(context, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            || launchIntent(context, Intent(Settings.ACTION_SETTINGS))

    fun openStorageSettings(context: Context): Boolean =
        launchIntent(context, Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            || launchIntent(context, Intent(Settings.ACTION_MANAGE_ALL_APPLICATIONS_SETTINGS))
            || launchIntent(context, Intent(Settings.ACTION_SETTINGS))

    fun openDeveloperOrSystemInfo(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            launchIntent(context, Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))
                || launchIntent(context, Intent(Settings.ACTION_SETTINGS))
        } else {
            launchIntent(context, Intent(Settings.ACTION_SETTINGS))
        }

    private fun launchIntent(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
