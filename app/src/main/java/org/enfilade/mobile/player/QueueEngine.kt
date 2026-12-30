package org.enfilade.mobile.player

data class QueueItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
)

/**
 * Pure Kotlin queue state machine (no Android dependencies, unit-testable on JVM).
 */
class QueueEngine {
    private val items = mutableListOf<QueueItem>()
    var currentIndex: Int = -1
        private set

    fun snapshot(): List<QueueItem> = items.toList()

    fun current(): QueueItem? = items.getOrNull(currentIndex)

    fun load(queue: List<QueueItem>, startIndex: Int = 0) {
        items.clear()
        items.addAll(queue)
        currentIndex = if (items.isEmpty()) -1 else startIndex.coerceIn(0, items.lastIndex)
    }

    fun next(): Boolean {
        if (currentIndex + 1 >= items.size) return false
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
