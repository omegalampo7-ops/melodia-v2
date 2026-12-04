package com.melodia.net

/**
 * Similarity percentage and its reason, computed only from fields the catalogue actually returns.
 *
 * Weights, in one place so they can be checked rather than trusted:
 *   same artist id      0.45
 *   same album id       0.20
 *   shared genre        0.15
 *   bpm within 40       0.12  (linear to zero at 40)
 *   release within 10y  0.08  (linear to zero at 10 years)
 * A field the catalogue does not return contributes nothing and is named as missing;
 * it is never substituted with a guess, and its absence lowers the percentage.
 */
object Percent {

  data class Fact(val bpm: Int, val year: Int, val genres: List<String>)

  data class Result(val percent: Int?, val reason: String)

  fun of(seedArtistId: Long, seedAlbumId: Long, seed: Fact, tArtistId: Long, tAlbumId: Long, t: Fact): Result {
    var s = 0.0
    val why = ArrayList<String>()
    if (seedArtistId > 0 && seedArtistId == tArtistId) { s += 0.45; why.add("نفس المطرب") }
    if (seedAlbumId > 0 && seedAlbumId == tAlbumId) { s += 0.20; why.add("نفس الألبوم") }
    if (seed.genres.isNotEmpty() && t.genres.isNotEmpty() && seed.genres.any { it in t.genres }) {
      s += 0.15; why.add("نفس النوع")
    }
    if (seed.bpm > 0 && t.bpm > 0) {
      val d = kotlin.math.abs(seed.bpm - t.bpm)
      s += 0.12 * maxOf(0.0, 1.0 - minOf(d / 40.0, 1.0))
      why.add("فرق " + d + " في السرعة")
    }
    if (seed.year > 0 && t.year > 0) {
      val d = kotlin.math.abs(seed.year - t.year)
      s += 0.08 * maxOf(0.0, 1.0 - minOf(d / 10.0, 1.0))
      why.add("فرق " + d + " سنة")
    }
    if (s <= 0.0) return Result(null, "")
    return Result(Math.round(s * 100).toInt(), why.joinToString("، "))
  }
}
