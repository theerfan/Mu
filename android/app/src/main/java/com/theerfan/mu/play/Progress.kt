package com.theerfan.mu.play

import android.content.Context
import java.time.LocalDate

/** Best result per song/version plus a daily practice streak (SharedPreferences "progress"). */
class ProgressStore(context: Context) {
    data class Best(val stars: Int, val pct: Int, val score: Int)

    private val prefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)

    fun best(songId: String): Best? = prefs.getString("best_$songId", null)?.split(',')?.takeIf { it.size == 3 }?.let {
        runCatching { Best(it[0].toInt(), it[1].toInt(), it[2].toInt()) }.getOrNull()
    }

    /** Best result across Full, Simplified and Basics for a base song id (prefers Full when played). */
    fun bestAny(baseSongId: String): Best? = best(baseSongId)
        ?: listOf(best("$baseSongId@simplified"), best("$baseSongId@basics")).filterNotNull()
            .maxWithOrNull(compareBy<Best> { it.stars }.thenBy { it.pct })

    fun totalStars(): Int = prefs.all.entries.filter { it.key.startsWith("best_") }.sumOf { (it.value as? String)?.substringBefore(',')?.toIntOrNull() ?: 0 }

    /** Base song id (without @basics/@simplified suffix) so Home's "Continue playing" always finds the song. */
    val lastSongId: String? get() = prefs.getString("last_song", null)?.substringBefore('@')

    /** Days in a row with at least one finished play; 0 once a day is skipped. */
    fun streakDays(today: Long = LocalDate.now().toEpochDay()): Int =
        if (prefs.getLong("last_day", Long.MIN_VALUE) >= today - 1) prefs.getInt("streak", 0) else 0

    /** Records a finished play; returns true if it beat the previous best score. */
    fun record(progressKey: String, s: Summary, today: Long = LocalDate.now().toEpochDay()): Boolean {
        val prev = best(progressKey)
        val baseId = progressKey.substringBefore('@')
        val e = prefs.edit().putString("last_song", baseId)
        val last = prefs.getLong("last_day", Long.MIN_VALUE)
        if (last != today) e.putInt("streak", if (last == today - 1) prefs.getInt("streak", 0) + 1 else 1).putLong("last_day", today)
        val better = prev == null || s.score > prev.score
        if (better) {
            val pct = if (s.maxScore > 0) 100 * s.score / s.maxScore else 0
            e.putString("best_$progressKey", "${stars(s.score, s.maxScore)},$pct,${s.score}")
        }
        e.apply()
        return better && prev != null
    }

    /** Removes all saved scores for a song (Full + generated versions) and clears last_song if it pointed here. */
    fun deleteSong(baseSongId: String) {
        val e = prefs.edit()
            .remove("best_$baseSongId")
            .remove("best_$baseSongId@basics")
            .remove("best_$baseSongId@simplified")
        if (lastSongId == baseSongId) e.remove("last_song")
        e.apply()
    }
}
