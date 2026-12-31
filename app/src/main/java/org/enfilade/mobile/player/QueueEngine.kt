package org.enfilade.mobile.player

data class QueueItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
)

enum class RepeatMode(val label: String) {
    Off("Off"),
    All("All"),
    One("One"),
}

/**
 * Pure Kotlin queue state machine (no Android dependencies, unit-testable on JVM).
 */
class QueueEngine {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1
        private set
    var repeatMode: RepeatMode = RepeatMode.Off
        private set

    fun snapshot(): List<QueueItem> = items.toList()

    fun current(): QueueItem? = items.getOrNull(currentIndex)

    fun load(queue: List<QueueItem>, startIndex: Int = 0) {
        items.clear()
        items.addAll(queue)
        currentIndex = if (items.isEmpty()) -1 else startIndex.coerceIn(0, items.lastIndex)
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = when (repeatMode) {
            RepeatMode.Off -> RepeatMode.All
            RepeatMode.All -> RepeatMode.One
            RepeatMode.One -> RepeatMode.Off
        }
        return repeatMode
    }

    fun next(fromTrackEnd: Boolean = false): Boolean {
        if (items.isEmpty() || currentIndex < 0) return false
        if (fromTrackEnd && repeatMode == RepeatMode.One) {
            return true
        }
        if (currentIndex + 1 >= items.size) {
            if (repeatMode == RepeatMode.All) {
                currentIndex = 0
                return true
            }
            return false
        }
        currentIndex += 1
        return true
    }

    fun previous(positionMs: Long): Boolean {
        if (currentIndex < 0) return false
        if (positionMs > 3000L || currentIndex == 0) return false
        currentIndex -= 1
        return true
    }

    fun clear() {
        items.clear()
        currentIndex = -1
    }
}
