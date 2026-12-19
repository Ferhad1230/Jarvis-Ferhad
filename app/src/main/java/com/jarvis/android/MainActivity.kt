package com.jarvis.android

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.jarvis.android.core.PermissionGate
import com.jarvis.android.ui.JarvisRoot
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        PermissionGate.register(this) // STARTED-dən əvvəl qeydiyyat tələb olunur
        val controller = (application as JarvisApp).controller

        setContent { JarvisRoot(controller) }

        lifecycleScope.launch {
            val perms = ArrayList<String>()
            perms.add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            val ok = PermissionGate.ensure(this@MainActivity, perms.toTypedArray())
            if (PermissionGate.has(this@MainActivity, Manifest.permission.RECORD_AUDIO)) {
                try { startForegroundService(Intent(this@MainActivity, JarvisService::class.java)) } catch (_: Exception) {}
            }
            controller.start()
        }
    }

    override fun onDestroy() {
        PermissionGate.unregister()
        super.onDestroy()
    }
}
