package org.enfilade.mobile.playback

import org.json.JSONArray
import org.json.JSONObject

data class PendingPlaybackEvent(
    val trackId: String,
    val playedMs: Long,
    val positionMs: Long,
    val completed: Boolean,
    val startedAt: String, // RFC3339
)

interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
}

/**
 * Pure Kotlin FIFO queue for unsent playback events so offline plays survive app restarts
 * and are flushed later with their original started_at timestamp.
 */
class OfflineScrobbleQueue(
    private val store: KeyValueStore,
    private val key: String = "enfilade_pending_scrobbles",
    private val maxSize: Int = 500,
) {
    fun list(): List<PendingPlaybackEvent> {
        val raw = store.getString(key) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        PendingPlaybackEvent(
                            trackId = o.getString("track_id"),
                            playedMs = o.optLong("played_ms", 0L),
                            positionMs = o.optLong("position_ms", 0L),
                            completed = o.optBoolean("completed", false),
                            startedAt = o.optString("started_at", ""),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun enqueue(event: PendingPlaybackEvent) {
        val next = (list() + event).takeLast(maxSize)
        persist(next)
    }

    fun flush(sender: (PendingPlaybackEvent) -> Boolean): Pair<Int, Int> {
        val pending = list()
        if (pending.isEmpty()) return 0 to 0
        var sent = 0
        val remaining = mutableListOf<PendingPlaybackEvent>()
        for (i in pending.indices) {
            if (runCatching { sender(pending[i]) }.getOrDefault(false)) {
                sent += 1
            } else {
                remaining.addAll(pending.subList(i, pending.size))
                break
            }
        }
        persist(remaining)
        return sent to remaining.size
    }

    private fun persist(items: List<PendingPlaybackEvent>) {
        val arr = JSONArray()
        items.forEach { ev ->
            arr.put(
                JSONObject()
                    .put("track_id", ev.trackId)
                    .put("played_ms", ev.playedMs)
                    .put("position_ms", ev.positionMs)
                    .put("completed", ev.completed)
                    .put("started_at", ev.startedAt),
            )
        }
        store.putString(key, arr.toString())
    }
}
