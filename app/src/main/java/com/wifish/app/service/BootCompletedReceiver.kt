package com.wifish.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.wifish.app.WiFishApplication
import com.wifish.app.model.HotspotRunState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Log.i("BootCompletedReceiver", "Received $action — preparing WiFish database defaults.")
            val pendingResult = goAsync()
            val app = context.applicationContext as? WiFishApplication
            if (app == null) {
                pendingResult.finish()
                return
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    app.repository.ensureDefaultProfilesSeeded()
                    app.hotspotController.refreshMetricsCounts()
                } catch (e: Exception) {
                    Log.w("BootCompletedReceiver", "Boot init error: ${e.message}")
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
