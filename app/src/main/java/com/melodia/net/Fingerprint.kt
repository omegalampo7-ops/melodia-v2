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
    val audio = Pcm.decode(f) ?: return null
    if (audio.samples.isEmpty()) return null
    val fp = NativeChromaprint.fingerprintPcm(audio.samples, audio.sampleRate, audio.channels) ?: return null
    fp to audio.seconds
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
        // Copy into app-private storage first: a native library reading /sdcard directly
        // hits scoped storage, and fpcalc reports that badly.
        val tmp = java.io.File(ctx.cacheDir, "probe-" + f.name)
        val copied = runCatching {
          f.inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
          tmp.length()
        }.getOrDefault(-1L)
        android.util.Log.i("Melodia", "fp probe " + f.name + " copied=" + copied + " src=" + f.length())
        val r = if (copied > 0) ofFile(tmp) else null
        android.util.Log.i("Melodia", "fp probe " + f.name + " len=" + (r?.first?.length ?: -1) +
          " dur=" + (r?.second ?: -1) + " head=" + (r?.first?.take(16) ?: "-"))
      }
    }.start()
  }

  /**
   * Asks AcoustID what the fingerprint is. Sends the fingerprint and its duration, nothing else:
   * no audio, no file name, no account.
   */
  fun lookup(fp: String, duration: Int): Pair<String, String>? = runCatching {
    val key = com.melodia.BuildConfig.ACOUSTID_KEY
    if (key.isBlank()) return null
    val body = "client=" + java.net.URLEncoder.encode(key, "UTF-8") +
      "&meta=recordings+releasegroups" +
      "&duration=" + duration +
      "&fingerprint=" + java.net.URLEncoder.encode(fp, "UTF-8")
    val c = (java.net.URL("https://api.acoustid.org/v2/lookup").openConnection() as java.net.HttpURLConnection)
    c.requestMethod = "POST"
    c.doOutput = true
    c.connectTimeout = 12000
    c.readTimeout = 12000
    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
    c.outputStream.use { it.write(body.toByteArray()) }
    val text = c.inputStream.bufferedReader().readText()
    parseLookup(text)
  }.getOrNull()

  /**
   * Picks the best-scoring recording out of an AcoustID lookup response. Split out from the network
   * call so it can be tested on a captured payload. A score under [minScore] is not a match.
   */
  fun parseLookup(text: String, minScore: Double = 0.5): Pair<String, String>? = runCatching {
    val j = org.json.JSONObject(text)
    if (j.optString("status") != "ok") return null
    val results = j.optJSONArray("results") ?: return null
    var best: Pair<String, String>? = null
    var bestScore = 0.0
    for (i in 0 until results.length()) {
      val r = results.optJSONObject(i) ?: continue
      val sc = r.optDouble("score", 0.0)
      if (sc < minScore || sc <= bestScore) continue
      val recs = r.optJSONArray("recordings") ?: continue
      for (k in 0 until recs.length()) {
        val rec = recs.optJSONObject(k) ?: continue
        val title = rec.optString("title")
        val artists = rec.optJSONArray("artists")
        val artist = if (artists != null && artists.length() > 0)
          artists.optJSONObject(0)?.optString("name").orEmpty() else ""
        if (title.isNotBlank()) { best = artist to title; bestScore = sc; break }
      }
    }
    best
  }.getOrNull()

}
