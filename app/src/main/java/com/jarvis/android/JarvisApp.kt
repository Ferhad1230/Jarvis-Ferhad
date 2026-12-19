package com.jarvis.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.jarvis.android.core.JarvisController
import com.jarvis.android.core.ReminderStore

class JarvisApp : Application() {
    lateinit var controller: JarvisController
        private set

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(ReminderStore.CHANNEL_ID, "Anımsatıcılar", NotificationManager.IMPORTANCE_HIGH),
        )
        nm.createNotificationChannel(
            NotificationChannel(JarvisService.CHANNEL_ID, "JARVIS arka plan", NotificationManager.IMPORTANCE_LOW),
        )
        controller = JarvisController(this)
    }
}
