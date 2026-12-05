package com.melodia.net

import com.melodia.dsp.TrackFeatures
import com.melodia.dsp.cosine
import kotlin.math.abs

/**
 * Similarity from the audio itself, and from nothing else.
 *
 * Artist, album, genre and release year are not inputs here and must never become inputs: an
 * artist's own songs are not close to each other because of the artist name, and a shared genre
 * says nothing about how two tracks sound.
 *
 * Inputs, all measured on the decoded audio (the same 20 seconds for seed and candidate):
 *   timbre    MFCC mean vector cosine            0.30
 *   harmony   chroma vector cosine               0.25
 *   tempo     beat rate, octave-folded           0.20
 *   key       key + major/minor                  0.15
 *   energy    mean RMS level                     0.10
 *
 * The percentage returned here is the number that ranks the list; the screen shows the same value.
 */
object AudioScore {

  /** Bottom and top of the raw score band measured on the reference set (see ScoreTableTest). */
  private const val FLOOR = 0.62
  private const val CEILING = 0.93

  data class Result(val percent: Int?, val reason: String)

  private fun clamp01(x: Double) = if (x < 0.0) 0.0 else if (x > 1.0) 1.0 else x

  /** Cosine similarity of two MFCC mean vectors, stretched so that 0.60 maps to 0 and 1.0 to 1. */
  private fun timbre(a: TrackFeatures, b: TrackFeatures) =
    clamp01((cosine(a.mfccMean, b.mfccMean) - 0.60) / 0.40)

  /** Cosine similarity of two chroma vectors, stretched so that 0.30 maps to 0 and 1.0 to 1. */
  private fun harmony(a: TrackFeatures, b: TrackFeatures) =
    clamp01((cosine(a.chroma, b.chroma) - 0.30) / 0.70)

  private fun tempo(a: TrackFeatures, b: TrackFeatures): Double {
    if (a.bpm <= 0.0 || b.bpm <= 0.0) return 0.0
    var d = abs(a.bpm - b.bpm)
    if (d > 60.0) d = abs(120.0 - d) // half/double time is the same pulse
    return clamp01(1.0 - d / 50.0)
  }

  private fun key(a: TrackFeatures, b: TrackFeatures): Double {
    if (a.keyPc < 0 || b.keyPc < 0) return 0.0
    if (a.keyPc == b.keyPc && a.isMajor == b.isMajor) return 1.0
    if (a.keyPc == b.keyPc) return 0.6
    // A major key and its relative minor share the same notes.
    val up = (b.keyPc - a.keyPc + 12) % 12
    val down = (a.keyPc - b.keyPc + 12) % 12
    if (a.isMajor != b.isMajor && (up == 9 || down == 9)) return 0.5
    return 0.0
  }

  private fun energy(a: TrackFeatures, b: TrackFeatures) =
    clamp01(1.0 - abs(a.rmsMean - b.rmsMean) / 0.12)

  fun of(a: TrackFeatures, b: TrackFeatures): Result {
    if (a.unanalyzable || b.unanalyzable) return Result(null, "")
    val t = timbre(a, b)
    val h = harmony(a, b)
    val p = tempo(a, b)
    val k = key(a, b)
    val e = energy(a, b)
    val raw = 0.30 * t + 0.25 * h + 0.20 * p + 0.15 * k + 0.10 * e
    // Calibration, measured on a fixed set of well-known pop/rock tracks: any two produced songs
    // land between 0.65 and 0.92 on the raw sum, so the raw number reads as "everything is 70%".
    // Stretching that band over 0..1 keeps the ordering and makes the percentage mean something.
    val s = clamp01((raw - FLOOR) / (CEILING - FLOOR))
    if (raw <= 0.0) return Result(null, "")
    val why = ArrayList<String>()
    when {
      k >= 0.99 -> why.add("نفس المقام")
      k >= 0.5 -> why.add("مقام قريب")
    }
    if (p >= 0.90) why.add("نفس السرعة")
    if (t >= 0.70) why.add("طابع صوتي قريب")
    if (h >= 0.70) why.add("توافق هارموني")
    if (e >= 0.80) why.add("طاقة قريبة")
    return Result(Math.round(s * 100).toInt(), why.take(2).joinToString("، "))
  }
}
