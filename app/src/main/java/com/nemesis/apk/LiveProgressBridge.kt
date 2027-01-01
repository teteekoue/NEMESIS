package com.nemesis.apk

import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight push bridge from the Python streaming thread to the active chat UI.
 * Avoids tight blind polling loops while coalescing bursty token callbacks safely on the main thread.
 */
object LiveProgressBridge {
    private val main = Handler(Looper.getMainLooper())
    private val scheduled = AtomicBoolean(false)
    @Volatile private var activeSessionId: String? = null
    @Volatile private var listener: (() -> Unit)? = null
    @Volatile private var lastEmitMs: Long = 0L
    private const val MIN_INTERVAL_MS = 60L

    fun register(sessionId: String, callback: () -> Unit) {
        activeSessionId = sessionId
        listener = callback
    }

    fun unregister(sessionId: String) {
        if (activeSessionId == sessionId) {
            activeSessionId = null
            listener = null
        }
    }

    @JvmStatic
    fun notify(sessionId: String) {
        val target = activeSessionId ?: return
        if (target != sessionId) return
        val cb = listener ?: return
        if (!scheduled.compareAndSet(false, true)) return
        val now = System.currentTimeMillis()
        val delay = (MIN_INTERVAL_MS - (now - lastEmitMs)).coerceAtLeast(0L)
        main.postDelayed({
            scheduled.set(false)
            if (activeSessionId == sessionId) {
                lastEmitMs = System.currentTimeMillis()
                try { cb() } catch (_: Throwable) {}
            }
        }, delay)
    }
}
