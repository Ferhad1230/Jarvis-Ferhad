package com.jarvis.android.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.jarvis.android.JarvisApp
import com.jarvis.android.MainActivity

/**
 * Ekran agenti başqa tətbiqdə işləyərkən JARVIS-in öz dialoqu görünmür.
 * Ona görə təsdiq sorğusu bildiriş (İcazə ver / Rədd et düymələri) kimi də göstərilir.
 */
object ConfirmNotify {
    const val CHANNEL = "jarvis_confirm"
    private const val ID = 4242

    fun show(ctx: Context, title: String, detail: String) {
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "JARVIS təsdiq", NotificationManager.IMPORTANCE_HIGH))
            fun act(ok: Boolean) = PendingIntent.getBroadcast(
                ctx, if (ok) 1 else 2,
                Intent(ctx, ConfirmReceiver::class.java).putExtra("ok", ok),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val open = PendingIntent.getActivity(ctx, 3, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("JARVIS: $title")
                .setContentText(detail.lineSequence().firstOrNull().orEmpty())
                .setStyle(Notification.BigTextStyle().bigText(detail))
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, android.R.drawable.ic_menu_send), "İcazə ver", act(true)).build())
                .addAction(Notification.Action.Builder(Icon.createWithResource(ctx, android.R.drawable.ic_menu_close_clear_cancel), "Rədd et", act(false)).build())
                .setOngoing(true)
                .build()
            nm.notify(ID, n)
        } catch (_: Exception) {}
    }

    fun clear(ctx: Context) {
        try { ctx.getSystemService(NotificationManager::class.java).cancel(ID) } catch (_: Exception) {}
    }
}

class ConfirmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ok = intent.getBooleanExtra("ok", false)
        (context.applicationContext as? JarvisApp)?.controller?.gate?.resolve(ok)
        ConfirmNotify.clear(context)
    }
}
