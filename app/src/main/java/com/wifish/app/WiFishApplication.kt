package com.wifish.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.wifish.app.data.HotspotRepository
import com.wifish.app.engine.HotspotController

class WiFishApplication : Application() {

    lateinit var repository: HotspotRepository
        private set

    lateinit var hotspotController: HotspotController
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannels()
        repository = HotspotRepository(this)
        hotspotController = HotspotController(this, repository)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val monitorChannel = NotificationChannel(
                CHANNEL_MONITOR,
                getString(R.string.notification_channel_monitor),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Ongoing status of the active Wi-Fi hotspot and client monitor"
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS,
                getString(R.string.notification_channel_alerts),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Instant alerts when wrong passwords are entered or unknown clients attempt to connect"
                enableVibration(true)
            }
            nm.createNotificationChannel(monitorChannel)
            nm.createNotificationChannel(alertChannel)
        }
    }

    companion object {
        const val CHANNEL_MONITOR = "wifish_hotspot_monitor"
        const val CHANNEL_ALERTS = "wifish_security_alerts"

        lateinit var instance: WiFishApplication
            private set
    }
}
