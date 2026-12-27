package com.pira.veloce

import java.util.ArrayDeque

/** In-memory, bounded connection history. Never upload or write credentials to storage. */
internal object TunnelLogs {
    data class Entry(val id: Long, val time: Long, val level: String, val source: String, val text: String)
    private const val LIMIT = 400
    private val entries = ArrayDeque<Entry>(LIMIT)
    private var nextId = 0L
    private var threshold = 3

    private fun rank(level: String) = when (level.lowercase()) {
        "trace" -> 0
        "debug" -> 1
        "info" -> 2
        "warning", "warn" -> 3
        "error" -> 4
        "fatal", "panic" -> 5
        "off" -> 6
        else -> 3
    }

    @Synchronized fun begin(level: String) {
        threshold = rank(level)
        entries.clear()
    }

    @Synchronized fun event(level: String, message: String, source: String = "APP") {
        if (rank(level) < threshold) return
        if (entries.size >= LIMIT) entries.removeFirst()
        entries.addLast(Entry(++nextId, System.currentTimeMillis(), level.uppercase(), source, message.take(2048)))
    }

    @Synchronized fun snapshot(): List<Entry> = entries.toList()
    @Synchronized fun clear() { entries.clear() }
}
