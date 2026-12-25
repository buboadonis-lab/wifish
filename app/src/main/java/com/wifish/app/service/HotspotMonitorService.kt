package com.wifish.app.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.wifish.app.MainActivity
import com.wifish.app.R
import com.wifish.app.WiFishApplication
import com.wifish.app.engine.HotspotAlert
import com.wifish.app.model.HotspotRunState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class HotspotMonitorService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var stateJob: Job? = null
    private var alertJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as WiFishApplication
        startForegroundWithNotification(buildOngoingNotification("WiFish Hotspot Monitor active"))

        stateJob = serviceScope.launch {
            app.hotspotController.liveState.collectLatest { state ->
                val text = if (state.runState == HotspotRunState.RUNNING) {
                    "SSID: ${state.activeSsid} · ${state.connectedCount} online · ${state.wrongPasswordCount} wrong pwd"
                } else {
                    state.statusMessage
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.notify(NOTIFICATION_ID_MONITOR, buildOngoingNotification(text))
            }
        }

        alertJob = serviceScope.launch {
            app.hotspotController.alerts.collect { alert ->
                when (alert) {
                    is HotspotAlert.WrongPassword -> {
                        val r = alert.record
                        val pwdDisplay = if (r.isPlaintextCaptured) "Wrong password: \"${r.enteredPassword}\"" else "WPA Handshake / PSK Mismatch"
                        postAlertNotification(
                            id = ALERT_NOTIFICATION_BASE + (System.currentTimeMillis() % 10000).toInt(),
                            title = "Wrong Wi-Fi Password on ${r.ssid}",
                            body = "$pwdDisplay · ${r.vendor} (${r.ipAddress.ifBlank { r.macAddress }})${if (r.wasAutoBlocked) " [AUTO-BLOCKED]" else ""}"
                        )
                    }
                    is HotspotAlert.AutoBlocked -> {
                        postAlertNotification(
                            id = ALERT_NOTIFICATION_BASE + 1,
                            title = "Intruder Auto-Blocked",
                            body = "Blocked ${alert.mac} (${alert.ip}) after ${alert.attempts} wrong password attempts."
                        )
                    }
                    is HotspotAlert.NewClient -> {
                        postAlertNotification(
                            id = ALERT_NOTIFICATION_BASE + 2,
                            title = "New Device Connected",
                            body = "${alert.vendor} · ${alert.ip.ifBlank { alert.mac }}"
                        )
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val app = application as WiFishApplication
                serviceScope.launch {
                    app.hotspotController.stopHotspot()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            ACTION_START -> {
                startForegroundWithNotification(buildOngoingNotification("Hotspot monitor running"))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stateJob?.cancel()
        alertJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startForegroundWithNotification(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            startForeground(NOTIFICATION_ID_MONITOR, notification, type)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_MONITOR,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID_MONITOR, notification)
        }
    }

    private fun buildOngoingNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, HotspotMonitorService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, WiFishApplication.CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_stat_wifish)
            .setContentTitle("WiFish Hotspot Manager")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(
                NotificationCompat.Action.Builder(R.drawable.ic_stat_wifish, "Stop Hotspot", stopPending).build()
            )
            .build()
    }

    private fun postAlertNotification(id: Int, title: String, body: String) {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, id, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(this, WiFishApplication.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_wifish)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        try {
            nm.notify(id, notif)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS permission not granted yet
        }
    }

    companion object {
        const val ACTION_START = "com.wifish.app.ACTION_START_MONITOR"
        const val ACTION_STOP = "com.wifish.app.ACTION_STOP_MONITOR"
        const val NOTIFICATION_ID_MONITOR = 1001
        const val ALERT_NOTIFICATION_BASE = 2000

        fun start(context: Context) {
            val intent = Intent(context, HotspotMonitorService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, HotspotMonitorService::class.java).apply {
                action = ACTION_STOP
            }
            context.stopService(intent)
        }
    }
}
