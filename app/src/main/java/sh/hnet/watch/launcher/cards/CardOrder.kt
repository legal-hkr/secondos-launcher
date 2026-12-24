package sh.hnet.watch.launcher.cards

/**
 * The cards' order as it is kept: their keys ([Card.key]), also of tiles whose app isn't there at the moment – they
 * keep their places, and are back in them with the app.
 */
object CardOrder {
    /** [key] one place on ([by] 1) or back (-1) among those there are ([shown]); at an end it stays. */
    fun moved(kept: List<String>, key: String, by: Int, shown: List<String>): List<String> {
        val at = shown.indexOf(key)
        val other = if (at < 0) null else shown.getOrNull(at + by)
        return if (other == null) kept else kept.map { if (it == key) other else if (it == other) key else it }
    }

    fun without(kept: List<String>, key: String): List<String> = kept - key

    /** [key] at the end; one that is there already stays where it is. */
    fun with(kept: List<String>, key: String): List<String> = if (key in kept) kept else kept + key

    /**
     * [new], chosen elsewhere (on the phone) as a whole from those [there] are: each once, and none that isn't there.
     * It says nothing of those whose app is away, so they stay among the others where they were.
     */
    fun chosen(kept: List<String>, new: List<String>, there: Collection<String>): List<String> {
        val chosen = new.distinct().filter { it in there }
        val order = chosen.iterator()
        val renewed = kept.filter { it !in there || it in chosen }.map { if (it in there) order.next() else it }
        return renewed + order.asSequence()
    }
}
