package com.espwatch.bridge

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class MainApplication : Application() {

    companion object {
        const val CHANNEL_ID = "esp_watch_channel"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "ESP Watch Bridge",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the xDrip+ to ESP32 Watch bridge running in the background"
            setShowBadge(false)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}
