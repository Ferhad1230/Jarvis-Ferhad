package com.jarvis.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Bildiriş panelindəki STOP düyməsi: tətbiqdəki STOP ilə eyni əməliyyat (səs, cavab, alət və ekran əməliyyatları dayanır). */
class StopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val app = context.applicationContext as? JarvisApp ?: return
        app.controller.stopSpeaking()
    }
}
