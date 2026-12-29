package com.theerfan.mu.audio

/** Keep recent host observations in memory so a short-lived attachment is
 * visible in Copy USB details. Never retain USB names, paths or serials. */
internal class UsbHistory {
    private val changes = ArrayDeque<Pair<Long, String>>()
    private var last: UsbStatus? = null
    private var scans = 0

    fun record(nowMs: Long, status: UsbStatus) {
        scans++
        if (status == last) return
        last = status
        val state = when {
            status.scanFailed -> "scan failed"
            status.devices.isEmpty() -> "empty"
            else -> status.devices.take(6).joinToString { "%04x:%04x".format(it.vendor, it.product) } +
                if (status.spark != null) " access=${status.allowed}" else ""
        }
        if (changes.size == 8) changes.removeFirst()
        changes.addLast(nowMs to state)
    }

    fun report(nowMs: Long) = buildString {
        append("USB scans=$scans · recent changes")
        for ((time, state) in changes) append("\n  ${nowMs - time} ms ago · $state")
    }
}
