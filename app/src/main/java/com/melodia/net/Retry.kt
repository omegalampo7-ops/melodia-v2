package com.melodia.net

/**
 * Decides whether a search that found nothing should be tried once more with a catalogue's own
 * guess at the song.
 *
 * The rule is deliberately narrow: a search that already produced an answer is never touched, so
 * the list he sees for a normal query keeps exactly the same rows in the same order. Only an empty
 * screen can be replaced, and only by a phrase that differs from what he typed.
 */
object Retry {
  fun query(typed: String, answerFound: Boolean, guessed: Hit?): String? {
    if (answerFound) return null
    val g = guessed ?: return null
    val title = g.title.trim()
    if (title.isBlank()) return null
    val q = listOf(g.artist.trim(), title).filter { it.isNotBlank() }.joinToString(" ")
    if (q.isBlank()) return null
    if (q.equals(typed.trim(), ignoreCase = true)) return null
    return q
  }
}
