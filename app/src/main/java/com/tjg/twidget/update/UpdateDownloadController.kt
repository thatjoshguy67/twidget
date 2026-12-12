package com.tjg.twidget.update

/** One process-local update transfer can be paused, resumed, or cancelled from its notification. */
object UpdateDownloadController {
    private val lock = Object()
    private var active = false
    private var paused = false
    private var stopped = false
    private var transferThread: Thread? = null

    /** Starts a transfer unless another update download is already active. */
    fun tryBegin(): Boolean = synchronized(lock) {
        if (active) return@synchronized false
        active = true
        paused = false
        stopped = false
        true
    }

    fun finish() = synchronized(lock) {
        active = false
        paused = false
        stopped = false
        transferThread = null
        lock.notifyAll()
    }

    fun pause() = synchronized(lock) {
        if (active) paused = true
    }

    fun resume() = synchronized(lock) {
        if (!active) return@synchronized
        paused = false
        lock.notifyAll()
    }

    fun stop() = synchronized(lock) {
        if (!active) return@synchronized
        stopped = true
        paused = false
        transferThread?.interrupt()
        lock.notifyAll()
    }

    fun isActive(): Boolean = synchronized(lock) { active }

    fun isPaused(): Boolean = synchronized(lock) { paused }

    /** Blocks the transfer while paused and returns false after Stop was selected. */
    fun awaitPermissionToContinue(): Boolean = synchronized(lock) {
        try {
            while (active && paused && !stopped) lock.wait()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return@synchronized false
        }
        active && !stopped && !Thread.currentThread().isInterrupted
    }

    internal fun <T> withTransferThread(transfer: () -> T): T {
        val thread = Thread.currentThread()
        synchronized(lock) { if (active) transferThread = thread }
        return try {
            transfer()
        } finally {
            synchronized(lock) { if (transferThread == thread) transferThread = null }
        }
    }
}
