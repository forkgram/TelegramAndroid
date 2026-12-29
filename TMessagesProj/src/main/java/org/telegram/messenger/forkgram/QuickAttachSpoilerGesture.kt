package org.telegram.messenger.forkgram

class QuickAttachSpoilerGesture<T : Any> {
    var index = -1
        private set
    var armed = false
        private set
    var invalid = false
        private set
    private var entry: T? = null

    fun select(index: Int, entry: T?) {
        if (armed || invalid) return
        this.index = if (entry == null) -1 else index
        this.entry = entry
    }

    fun arm(index: Int, entry: T?): Boolean {
        if (invalid || armed || !matches(index, entry)) return false
        armed = true
        return true
    }

    fun rebind(index: Int, entry: T?) {
        if (this.index == index && !matches(index, entry)) invalid = true
    }

    fun canCommit(index: Int, entry: T?, overTarget: Boolean): Boolean =
        armed && !invalid && overTarget && matches(index, entry)

    private fun matches(index: Int, entry: T?): Boolean =
        this.index == index && this.entry != null && this.entry === entry

    fun reset() {
        index = -1
        entry = null
        armed = false
        invalid = false
    }
}
