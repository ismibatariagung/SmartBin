package com.smartbin.monitoring.repository

/**
 * Handle untuk melepas listener Firebase realtime.
 * Panggil [remove] di onDestroyView / onDestroy agar tidak terjadi kebocoran
 * memori dan callback ganda.
 */
fun interface ListenerRegistration {
    fun remove()
}
