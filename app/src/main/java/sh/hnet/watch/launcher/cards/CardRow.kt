package sh.hnet.watch.launcher.cards

/**
 * The face and the cards beside it as one row that is a loop (owner, 24 Dec 2026): the face, the cards in their order,
 * the face again. A pager has no loops, so its pages repeat, and there are so many of them that nobody comes to an end.
 * Pages are counted from one that shows the face ("along"); which one that is changes whenever the row is set anew.
 *
 * **The number of pages never changes, and the row never jumps far:** the pager composes whatever lies between the
 * pages it kept around the last place and the new one (Compose Foundation 1.13) – thousands of pages, and the memory is
 * gone (seen on the emulator). The page on the screen gets something else to show instead.
 */
object CardRow {
    const val PAGES = 1_000_000

    /** As far from either end. */
    const val START = PAGES / 2

    /** What the page [along] pages from the face shows: 0 the face, 1 the first card. */
    fun place(along: Int, cards: Int): Int = along.mod(cards + 1)

    /** How far the row stands from the nearest face, in pages: 0 – at it, above 0 – past it, below 0 – before it, from 1 on either way a card covers it. */
    fun fromFace(along: Int, offset: Float, cards: Int): Float {
        val round = cards + 1
        val passed = place(along, cards) + offset
        return if (passed > round / 2f) passed - round else passed
    }

    /** Where the row stands among the face and the cards, 0 the face: what the page indicator tells. Between the last card and the face again it is at the one it is nearer to: the indicator has no loop. */
    fun inRound(along: Int, offset: Float, cards: Int): Float = (place(along, cards) + offset).coerceIn(0f, cards.toFloat())
}
