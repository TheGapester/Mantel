package com.family.mantel

/** The running order. Pure logic: no Android, no loading. */
class Playlist<T>(private val shuffler: (List<T>) -> List<T> = { it.shuffled() }) {
    var items: List<T> = emptyList(); private set
    var index = -1; private set
    private var shuffled = false
    val current: T? get() = items.getOrNull(index)

    /** Takes a new set of photos. If nothing changed, the order is left alone. */
    fun update(fresh: List<T>, shuffle: Boolean) {
        if (shuffle == shuffled && fresh.size == items.size && fresh.toSet() == items.toSet()) return
        shuffled = shuffle
        val showing = current
        items = if (shuffle) shuffler(fresh) else fresh
        if (shuffle) bringToFront(showing)
        index = if (showing == null) -1 else items.indexOf(showing)
    }

    /** Photos to try, nearest first, going forward (1) or back (-1). */
    fun upcoming(direction: Int): List<T> {
        val n = items.size
        val from = if (index < 0 && direction < 0) 0 else index
        return List(n) { items[Math.floorMod(from + direction * (it + 1), n)] }
    }

    fun moveTo(item: T, direction: Int) {
        val to = items.indexOf(item)
        if (to < 0) return
        val wrapped = direction > 0 && index >= 0 && to <= index
        index = to
        if (wrapped && shuffled) {
            items = shuffler(items)
            bringToFront(item)
            index = 0
        }
    }

    private fun bringToFront(item: T?) {
        if (item != null && item in items) items = listOf(item) + (items - item)
    }
}
