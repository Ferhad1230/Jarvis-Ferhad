package com.jarvis.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.jarvis.ui.screens.Mark2HudScreen

/**
 * Nümunə activity — Mark2HudScreen-i öz layihənizə qoşmaq üçün bu faylı
 * mövcud MainActivity-nizə uyğunlaşdıra, ya da olduğu kimi istifadə edə bilərsiniz.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Mark2HudScreen()
                }
            }
        }
    }
}
