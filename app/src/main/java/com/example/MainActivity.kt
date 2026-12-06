package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.ui.DoorbellApp
import com.example.ui.theme.QRDoorbellTheme
import com.example.util.DoorbellNotifier

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DoorbellNotifier.ensureChannels(this)
        setContent {
            QRDoorbellTheme {
                DoorbellApp()
            }
        }
    }
}
