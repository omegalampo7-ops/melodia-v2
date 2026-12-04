package com.melodia.net

import android.content.Context
import android.net.Uri

/**
 * Acoustic fingerprint of a local file, for the case where the file has no usable tags.
 * Nothing is uploaded here: the fingerprint is numbers, and only those go to AcoustID.
 */
object Fingerprint {

  /** Returns fingerprint to duration in seconds, or null when the file cannot be read. */
  fun of(ctx: Context, uri: Uri): Pair<String, Int>? = runCatching {
    val tmp = java.io.File(ctx.cacheDir, "fp-" + System.nanoTime() + ".bin")
    ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
    try { ofFile(tmp) } finally { tmp.delete() }
  }.getOrNull()

  fun ofFile(f: java.io.File): Pair<String, Int>? = runCatching {
    val out = com.geecko.fpcalc.FpCalc.fpCalc(arrayOf("-json", f.absolutePath))
    val j = org.json.JSONObject(out)
    val fp = j.optString("fingerprint")
    if (fp.isBlank()) null else fp to j.optInt("duration")
  }.getOrNull()

  /** Test hook: if a probe file was pushed to the device, fingerprint it and log the result. */
  fun probe(ctx: Context) {
    val candidates = listOf(
      java.io.File("/sdcard/Download/melodia-probe.mp3"),
      java.io.File("/sdcard/Download/melodia-probe.m4a"),
      java.io.File("/sdcard/Download/melodia-probe.wav")
    ).filter { it.exists() }
    if (candidates.isEmpty()) return
    Thread {
      for (f in candidates) {
        val r = ofFile(f)
        android.util.Log.i("Melodia", "fp probe " + f.name + " len=" + (r?.first?.length ?: -1) +
          " dur=" + (r?.second ?: -1) + " head=" + (r?.first?.take(24) ?: "-"))
      }
    }.start()
  }
}
