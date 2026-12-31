package app.finanzas.lock

class LockPolicy(private val clock: () -> Long) {
    var isLocked: Boolean = true
        private set
    private var backgroundAt: Long? = null

    fun onBackground() {
        if (backgroundAt == null) backgroundAt = clock()
    }

    fun onForeground() {
        backgroundAt?.let { if (clock() - it >= 60_000L) isLocked = true }
        backgroundAt = null
    }

    fun lock() { isLocked = true }

    fun onUnlocked() { isLocked = false }
}
