package com.melodia.net

/**
 * The list the screen shows, from the scored rows. Three rules, in order:
 *  1. rank by the number that is shown, so the order never disagrees with the percentages;
 *  2. one slot per artist, unless fewer than four artists survive and there is nothing else close;
 *  3. drop rows under 25%, but only while four rows survive the cut: a shorter list of right rows
 *     beats a broken-looking screen.
 */
object Display {
  const val MAX_ROWS = 6
  const val FLOOR = 25
  const val MIN_ROWS = 4

  fun rows(rows: List<Similar.Row>): List<Similar.Row> {
    val ranked = rows.sortedWith(compareByDescending<Similar.Row> { it.percent ?: -1 }.thenBy { it.track.id })
    val oneEach = ArrayList<Similar.Row>()
    val artists = HashSet<String>()
    for (r in ranked) if (artists.add(r.track.artist.lowercase().trim())) oneEach.add(r)
    val spread = if (oneEach.size >= MIN_ROWS) oneEach else ranked
    val floored = spread.filter { (it.percent ?: 0) >= FLOOR }
    return (if (floored.size >= MIN_ROWS) floored else spread).take(MAX_ROWS)
  }
}
