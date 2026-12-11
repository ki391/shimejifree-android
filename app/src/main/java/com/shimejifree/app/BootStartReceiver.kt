package com.shimejifree.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

class BootStartReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val prefs = context.getSharedPreferences(ShimejiOverlayService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("auto_boot", false)) return
        if (!Settings.canDrawOverlays(context)) return

        runCatching {
            context.startForegroundService(Intent(context, ShimejiOverlayService::class.java))
        }
    }
}
