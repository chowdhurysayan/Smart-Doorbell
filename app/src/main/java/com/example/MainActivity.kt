package com.example

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SettingsDataStore
import com.example.ui.DoorbellApp
import com.example.ui.theme.QRDoorbellTheme
import com.example.util.DoorbellNotifier
import com.example.util.NotificationDeepLink
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var pendingDeepLink by mutableStateOf<NotificationDeepLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DoorbellNotifier.ensureChannels(this)
        handleDeepLinkIntent(intent)

        setContent {
            val dataStore = remember(applicationContext) { SettingsDataStore(applicationContext) }
            val scope = rememberCoroutineScope()
            val storedDarkTheme by dataStore.darkThemeFlow.collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()
            val isDarkTheme = storedDarkTheme ?: systemDark

            LaunchedEffect(isDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkTheme) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            QRDoorbellTheme(darkTheme = isDarkTheme) {
                DoorbellApp(
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = {
                        val nextDark = !isDarkTheme
                        scope.launch {
                            dataStore.setDarkTheme(nextDark)
                        }
                    },
                    notificationDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = {
                        pendingDeepLink = null
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        val deepLink = DoorbellNotifier.parseDeepLink(intent) ?: return
        pendingDeepLink = deepLink
        DoorbellNotifier.clearDeepLinkExtras(intent)
    }
}
