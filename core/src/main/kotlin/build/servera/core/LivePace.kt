package build.servera.core

/** How long a screen waits before it loads again. */
object LivePace {
    /**
     * `asked` is how often it looks where nothing tells of changes. While the installation `tells`, it waits for that,
     * with a slower look as a safety net. What is `busy` is looked at as often as without: not every end is told.
     */
    fun seconds(asked: Long, tells: Boolean, busy: Boolean): Long = if (!tells || busy) asked else maxOf(asked * 4, 60)
}
