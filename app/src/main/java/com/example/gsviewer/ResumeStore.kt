package com.example.gsviewer

import android.content.Context

/**
 * Where each video was left, kept for 30 days: when the video is opened again (from the history, a playlist,
 * a link, anywhere) it continues from there. One small entry per video: "position;length;when".
 */
object ResumeStore {
    private const val PREFS = "gsviewer_resume_v1"
    private const val PREFIX = "p_"
    const val KEEP_DAYS = 30
    private const val MAX_ENTRIES = 2000

    const val MIN_SAVE_SEC = 10.0        // before this the video has hardly begun
    const val MIN_RESUME_SEC = 30.0      // continuing a few seconds into a video is not worth it
    private const val MIN_LENGTH_SEC = 30.0
    private const val FINISHED_MARGIN_SEC = 15.0
    private const val FINISHED_PART = 0.97
    private const val REWIND_SEC = 3.0   // continue slightly before the exact spot

    data class Entry(val positionSec: Double, val durationSec: Double, val updatedAt: Long)

    // ------------------------------------------------------------------ rules (pure, tested without a phone)

    /** Watched to the end (the last seconds / 97 %): next time it starts from the beginning. */
    fun isFinished(position: Double, duration: Double): Boolean =
        duration > 0 && (position >= duration - FINISHED_MARGIN_SEC || position >= duration * FINISHED_PART)

    /** Worth remembering: a known length of at least 30 s, really started, not finished (live streams never). */
    fun shouldRemember(position: Double, duration: Double): Boolean =
        position.isFinite() && duration.isFinite() && duration >= MIN_LENGTH_SEC &&
            position >= MIN_SAVE_SEC && !isFinished(position, duration)

    fun cutoff(now: Long): Long = now - KEEP_DAYS * 24L * 60L * 60L * 1000L

    fun encode(entry: Entry): String = entry.positionSec.toString() + ";" + entry.durationSec + ";" + entry.updatedAt

    fun decode(text: String?): Entry? {
        if (text == null) return null
        val parts = text.split(';')
        if (parts.size != 3) return null
        val position = parts[0].toDoubleOrNull() ?: return null
        val duration = parts[1].toDoubleOrNull() ?: return null
        val at = parts[2].toLongOrNull() ?: return null
        return Entry(position, duration, at)
    }

    /** The second at which the video should continue (a little before where it was left), or null. */
    fun resumePoint(entry: Entry?, now: Long): Long? {
        if (entry == null || entry.updatedAt < cutoff(now)) return null
        if (!shouldRemember(entry.positionSec, entry.durationSec)) return null
        if (entry.positionSec < MIN_RESUME_SEC) return null
        return maxOf(0.0, entry.positionSec - REWIND_SEC).toLong()
    }

    // ------------------------------------------------------------------ storage

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Remembers the position (or forgets the video when it was watched to the end). */
    fun save(context: Context, videoId: String, position: Double, duration: Double, now: Long = System.currentTimeMillis()) {
        val key = PREFIX + videoId
        if (duration >= MIN_LENGTH_SEC && isFinished(position, duration)) {
            prefs(context).edit().remove(key).apply()
            return
        }
        if (!shouldRemember(position, duration)) return
        prefs(context).edit().putString(key, encode(Entry(position, duration, now))).apply()
    }

    fun get(context: Context, videoId: String): Entry? = decode(prefs(context).getString(PREFIX + videoId, null))

    fun resumePointFor(context: Context, videoId: String, now: Long = System.currentTimeMillis()): Long? =
        resumePoint(get(context, videoId), now)

    fun remove(context: Context, videoId: String) {
        prefs(context).edit().remove(PREFIX + videoId).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    /** Forgets everything older than 30 days (and, in the unlikely case of too many entries, the oldest ones). */
    fun purge(context: Context, now: Long = System.currentTimeMillis()) {
        val all = prefs(context).all
        val keep = ArrayList<Pair<String, Long>>()
        val editor = prefs(context).edit()
        for ((key, value) in all) {
            if (!key.startsWith(PREFIX)) continue
            val entry = decode(value as? String)
            if (entry == null || entry.updatedAt < cutoff(now)) editor.remove(key) else keep.add(Pair(key, entry.updatedAt))
        }
        if (keep.size > MAX_ENTRIES) {
            keep.sortBy { it.second }
            keep.take(keep.size - MAX_ENTRIES).forEach { editor.remove(it.first) }
        }
        editor.apply()
    }
}
