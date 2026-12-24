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
}
