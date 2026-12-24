package com.example.util

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks whether the app UI is currently visible so background monitoring only posts
 * ringing/message notifications when the app is closed or backgrounded (preventing duplicates).
 */
object AppVisibilityTracker {
    private val foreground = AtomicBoolean(false)
    private val activeTabRoute = AtomicReference<String?>(null)

    val isAppInForeground: Boolean
        get() = foreground.get()

    val currentTabRoute: String?
        get() = activeTabRoute.get()

    fun setForeground(inForeground: Boolean) {
        foreground.set(inForeground)
    }

    fun setActiveTab(routeId: String?) {
        activeTabRoute.set(routeId)
    }
}

data class NotificationDeepLink(
    val targetTab: String,
    val messageId: String? = null,
    val callId: String? = null,
    val eventId: Long = System.nanoTime()
)
