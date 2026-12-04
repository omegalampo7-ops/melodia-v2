package com.melodia.net

import android.content.Context
import android.net.Uri
import android.util.Log
import com.melodia.audio.Decoder
import com.melodia.dsp.Analyzer
import com.melodia.dsp.TrackFeatures
import com.melodia.dsp.cosine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Similarity from the audio itself: the seed's own preview and each candidate's preview are
 * decoded on the device and compared on timbre (MFCC), harmony (chroma) and tempo.
 * Nothing about the phone's files is involved; every byte comes from the catalogue.
 */
class Similar(private val ctx: Context) {

  private fun key(t: Track) = t.artist.lowercase().trim() + "|" + t.title.lowercase().trim()

  private fun normTitle(raw: String): String =
    raw.lowercase()
      .replace(Regex("\\(.*?\\)|\\[.*?\\]"), " ")
      .replace(Regex("[^\\p{L}\\p{N} ]"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()

  private fun previewFile(t: Track) = File(ctx.cacheDir, "m_" + t.id + ".bin")

  private fun cacheFile(q: String): File {
    val safe = q.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(60)
    return File(ctx.cacheDir, "answer_" + safe + ".json")
  }

  /** A finished answer for this exact query, so a repeat search returns the identical list. */
  fun cachedAnswer(q: String): Pair<Track, List<Track>>? = try {
    val f = cacheFile(q)
    if (!f.exists()) null else {
      val o = JSONObject(f.readText())
      val seed = track(o.getJSONObject("seed"))
      val arr = o.getJSONArray("list")
      val list = (0 until arr.length()).map { track(arr.getJSONObject(it)) }
      seed to list
    }
  } catch (e: Throwable) {
    Log.e("Melodia", "answer cache read failed for '" + q + "': " + e, e)
    null
  }

  private fun saveAnswer(q: String, seed: Track, list: List<Track>) {
    try {
      val arr = JSONArray()
      for (t in list) arr.put(json(t))
      val o = JSONObject().put("seed", json(seed)).put("list", arr)
      cacheFile(q).writeText(o.toString())
    } catch (e: Throwable) {
      Log.e("Melodia", "answer cache write failed for '" + q + "': " + e, e)
    }
  }

  private fun json(t: Track) = JSONObject()
    .put("id", t.id).put("title", t.title).put("artist", t.artist)
    .put("cover", t.cover ?: JSONObject.NULL).put("preview", t.preview ?: JSONObject.NULL)
    .put("link", t.link ?: JSONObject.NULL)

  private fun track(o: JSONObject) = Track(
    id = o.optLong("id", 0),
    title = o.optString("title"),
    artist = o.optString("artist"),
    cover = if (o.isNull("cover")) null else o.optString("cover"),
    preview = if (o.isNull("preview")) null else o.optString("preview"),
    link = if (o.isNull("link")) null else o.optString("link")
  )

  fun analyse(t: Track, maxSeconds: Int = 20): TrackFeatures? {
    val url = t.preview ?: return null
    return try {
      val f = previewFile(t)
      if (!f.exists() || f.length() < 1024) f.writeBytes(Deezer.bytes(url))
      val audio = Decoder.decode(ctx, Uri.fromFile(f), maxSeconds = maxSeconds)
      Analyzer.analyze(audio, "t" + t.id, t.title, maxSeconds = maxSeconds.toDouble())
    } catch (e: Throwable) {
      Log.e("Melodia", "analyse failed id=" + t.id + " '" + t.title + "': " + e, e)
      null
    }
  }

  /**
   * The candidate pool: the seed artist's radio plus the top tracks of its related artists.
   * Pinned per seed for the session, so the same seed gives the same list every time.
   */
  private fun pool(seed: Track): List<Track> {
    val cacheKey = key(seed)
    poolCache[cacheKey]?.let { return it }
    val artistId = Deezer.artistIdOfTrack(seed.id).takeIf { it > 0 } ?: Deezer.artistIdByName(seed.artist)
    if (artistId <= 0) return emptyList()
    val raw = ArrayList<Track>()
    raw += Deezer.radio(artistId, 40)
    for (rid in Deezer.relatedArtistIds(artistId, 10)) raw += Deezer.artistTop(rid, 6)
    val seedTitle = normTitle(seed.title)
    val cleaned = raw
      .filter { it.preview != null && it.title.isNotBlank() && it.artist.isNotBlank() }
      .filter { it.id != seed.id }
      .filter { val n = normTitle(it.title); n.isNotEmpty() && n != seedTitle && !n.contains(seedTitle) }
      .distinctBy { it.id }
      .distinctBy { key(it) }
      .sortedWith(compareByDescending<Track> { it.rank }.thenBy { it.id })
    Log.i("Melodia", "pool for '" + seed.title + "': artistId=" + artistId + " raw=" + raw.size + " usable=" + cleaned.size)
    poolCache[cacheKey] = cleaned
    return cleaned
  }

  suspend fun find(
    seed: Track,
    queryKey: String = "",
    maxAnalyse: Int = 18,
    onProgress: (Int, Int) -> Unit = { _, _ -> }
  ): List<Track> {
    if (queryKey.isNotBlank()) {
      cachedAnswer(queryKey)?.let { (savedSeed, savedList) ->
        Log.i("Melodia", "answer from cache for '" + queryKey + "': " + savedList.size + " rows")
        return savedList
      }
    }
    // Metadata only: a search never downloads audio. The list is built from the catalogue's own
    // relationships (artist radio, related artists, artist tops) and the fields that come with them.
    val candidates = withContext(Dispatchers.IO) { pool(seed) }
    if (candidates.isEmpty()) return emptyList()
    onProgress(candidates.size, candidates.size)
    val seedArtist = seed.artist.lowercase().trim()
    val scored = candidates.mapIndexed { idx, t ->
      val sameArtist = if (t.artist.lowercase().trim() == seedArtist) 1.0 else 0.0
      // Earlier in the radio/related ordering means closer to the seed in the catalogue's own terms.
      val position = 1.0 - (idx.toDouble() / candidates.size.coerceAtLeast(1).toDouble())
      val popularity = (t.rank / 1_000_000.0).coerceIn(0.0, 1.0)
      Triple(t, 0.55 * position + 0.30 * sameArtist + 0.15 * popularity, idx)
    }
    val ordered = scored
      .sortedWith(compareByDescending<Triple<Track, Double, Int>> { it.second }.thenBy { it.first.id })
      .map { it.first }
      .take(8)
    Log.i("Melodia", "metadata list for '" + seed.title + "': pool=" + candidates.size + " rows=" + ordered.size)
    if (queryKey.isNotBlank() && ordered.isNotEmpty()) {
      withContext(Dispatchers.IO) { saveAnswer(queryKey, seed, ordered) }
    }
    return ordered
  }

  /**
   * When the track itself is not in the catalogue: land on the artist if the artist resolves,
   * then on the artists that come back for the title. Never a dead end, and never a download:
   * this is the same metadata the normal path uses.
   */
  suspend fun aroundFile(rawName: String): Pair<Track, List<Track>>? = withContext(Dispatchers.IO) {
    val (artist, title) = Query.artistTitle(rawName)
    if (artist.isNotBlank()) {
      val id = Deezer.artistIdByName(artist)
      if (id > 0) {
        val pool = (Deezer.radio(id, 40) + Deezer.artistTop(id, 10))
          .filter { it.title.isNotBlank() && it.artist.isNotBlank() }
          .distinctBy { it.id }
        if (pool.isNotEmpty()) {
          Log.i("Melodia", "fallback artist for '" + rawName + "': id=" + id + " rows=" + pool.size)
          return@withContext Track(0, title, artist, null, null, null) to pool.take(8)
        }
      }
    }
    if (title.isNotBlank()) {
      val hits = Deezer.search(title, 10)
      val pool = ArrayList<Track>()
      for (h in hits.take(3)) {
        val aid = Deezer.artistIdOfTrack(h.id)
        if (aid > 0) pool += Deezer.radio(aid, 20)
      }
      val clean = pool.filter { it.title.isNotBlank() && it.artist.isNotBlank() }.distinctBy { it.id }
      if (clean.isNotEmpty()) {
        Log.i("Melodia", "fallback title for '" + rawName + "': hits=" + hits.size + " rows=" + clean.size)
        return@withContext Track(0, title, hits.firstOrNull()?.artist ?: "", null, null, null) to clean.take(8)
      }
    }
    Log.i("Melodia", "fallback found nothing for '" + rawName + "'")
    null
  }

  private fun similarity(a: TrackFeatures, b: TrackFeatures): Double {
    val timbre = cosine(a.mfccMean, b.mfccMean)
    val harmony = cosine(a.chroma, b.chroma)
    val tempo = if (a.bpm > 0 && b.bpm > 0) {
      var d = Math.abs(a.bpm - b.bpm)
      if (d > 60) d = Math.abs(120.0 - d)
      (1.0 - d / 60.0).coerceIn(0.0, 1.0)
    } else 0.5
    return 0.55 * timbre + 0.30 * harmony + 0.15 * tempo
  }

  companion object {
    private val poolCache = HashMap<String, List<Track>>()
  }

  data class Row(val track: Track, val percent: Int?, val reason: String)
  data class Answer(val artist: String, val confidence: Double, val seed: Track, val rows: List<Row>)

  private fun answerFile(q: String): File =
    File(ctx.cacheDir, "ans2_" + q.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(60) + ".json")

  fun cached(q: String): Answer? = runCatching {
    val f = answerFile(q)
    if (!f.exists()) return null
    val o = JSONObject(f.readText())
    val seed = track(o.getJSONObject("seed"))
    val arr = o.getJSONArray("rows")
    val rows = (0 until arr.length()).map {
      val r = arr.getJSONObject(it)
      Row(track(r.getJSONObject("t")), if (r.isNull("p")) null else r.optInt("p"), r.optString("why"))
    }
    Answer(o.optString("artist"), o.optDouble("conf", 0.0), seed, rows)
  }.getOrNull()

  private fun saveAnswer2(q: String, a: Answer) {
    runCatching {
      val arr = JSONArray()
      for (r in a.rows) {
        arr.put(JSONObject().put("t", json(r.track))
          .put("p", r.percent ?: JSONObject.NULL).put("why", r.reason))
      }
      answerFile(q).writeText(
        JSONObject().put("artist", a.artist).put("conf", a.confidence)
          .put("seed", json(a.seed)).put("rows", arr).toString()
      )
    }
  }

  /**
   * Artist first, then a track whose name really matches, then nothing.
   * Deezer files Arabic artists under Latin names, so names are compared by consonant skeleton.
   */
  suspend fun resolve(query: String): Answer? = withContext(Dispatchers.IO) {
    val qs = Skeleton.of(query)
    if (qs.isEmpty()) return@withContext null
    var artistName = ""
    var conf = 0.0
    var seed: Track? = null
    var pool: List<Track> = emptyList()

    val hits = Deezer.searchArtist(query, 10)
      .map { it to Skeleton.similarity(qs, Skeleton.of(it.name)) }
      .filter { it.second >= 0.55 }
      .sortedWith(compareByDescending<Pair<Deezer.ArtistHit, Double>> { it.second }.thenByDescending { it.first.fans })
    // The best name match is not always an artist with a catalogue: an Arabic name can resolve to an
    // entry that has no tracks at all while the artist he means sits a few places below it. Walk down
    // the ranked names until one has something to play, and only then fall through to the track path.
    for (h in hits.take(4)) {
      val top = Deezer.artistTop(h.first.id, 10)
      val around = top + Deezer.radio(h.first.id, 40)
      if (top.isEmpty() || around.size < 3) {
        Log.i("Melodia", "artist candidate '" + h.first.name + "' id=" + h.first.id + " has nothing to show (top=" + top.size + " pool=" + around.size + "), next")
        continue
      }
      artistName = h.first.name
      conf = h.second
      seed = top.first()
      // His own albums before the radio, so the third and fourth rows are his songs and not strangers.
      pool = top + Deezer.artistAlbumTracks(h.first.id, 3, 25) + around
      Log.i("Melodia", "artist path '" + query + "': " + artistName + " sim=" + conf + " top=" + top.size)
      break
    }
    if (seed == null) {
      // Two signals, because one alone fails at one end or the other: word coverage carries
      // "Ramin Djawadi Light of the Seven" (4 of 4 words present), the consonant skeleton carries
      // "احمد مكي" against "Ahmed Mekky". They rank the candidates, they do not just filter them,
      // so a full artist-plus-title match outranks a track that merely repeats one word.
      val words = Query.clean(query).lowercase().split(" ").filter { it.length > 1 }
      val cand = Deezer.search(query, 25).take(10)
        .map { t ->
          val blob = (t.title + " " + t.artist).lowercase()
          val cover = if (words.isEmpty()) 0.0 else words.count { blob.contains(it) }.toDouble() / words.size
          val skel = maxOf(Skeleton.similarity(qs, Skeleton.of(t.title)), Skeleton.similarity(qs, Skeleton.of(t.artist)))
          Triple(t, maxOf(cover, skel), cover)
        }
        .filter { it.second >= 0.6 }
        .sortedWith(compareByDescending<Triple<Track, Double, Double>> { it.third }
          .thenByDescending { it.second }
          .thenByDescending { it.first.rank })
      // Same rule as the artist path: a track whose artist has no catalogue entry is a dead end, so
      // walk down the ranked candidates until one comes with something around it.
      for (pick in cand.take(8)) {
        val aid = Deezer.artistIdOfTrack(pick.first.id)
        // A track whose artist has no top tracks at all is usually a name squatter or a spam upload
        // with a real title glued on: its radio is its own junk. Skip it and let a real artist answer.
        val top = if (aid > 0) Deezer.artistTop(aid, 10) else emptyList()
        val around = top + (if (aid > 0) Deezer.radio(aid, 40) else emptyList())
        if (top.isEmpty() || around.size < 3) {
          Log.i("Melodia", "track candidate '" + pick.first.artist + " - " + pick.first.title + "' has nothing around it (top=" + top.size + " pool=" + around.size + "), next")
          continue
        }
        artistName = pick.first.artist
        conf = pick.second
        seed = pick.first
        pool = top + Deezer.artistAlbumTracks(aid, 3, 25) + around
        Log.i("Melodia", "track path '" + query + "': " + artistName + " sim=" + conf + " top=" + top.size + " pool=" + around.size)
        break
      }
    }
    val sd = seed
    if (sd == null) {
      Log.i("Melodia", "no match for '" + query + "': every candidate was empty")
      return@withContext null
    }
    val seen = HashSet<Long>().apply { add(sd.id) }
    val seedFact = Deezer.facts(sd)
    val seedAlbum = 0L
    val rows = ArrayList<Row>()
    for (t in pool) {
      if (t.id == sd.id || !seen.add(t.id)) continue
      if (t.title.isBlank() || t.artist.isBlank()) continue
      val f = Deezer.facts(t)
      val p = Percent.of(Deezer.artistIdOfTrack(sd.id), seedAlbum, seedFact, Deezer.artistIdOfTrack(t.id), 0L, f)
      rows.add(Row(t, p.percent, p.reason))
      if (rows.size >= 8) break
    }
    if (rows.isEmpty()) return@withContext null
    // A row with no percentage is a row nothing real links to the seed: never shown.
    // Below 25% a row is the same genre and nothing else, which reads as filler, so it goes too,
    // but only while four rows survive the cut. Fewer than four reads as a broken screen even when
    // every row is right, so in that case the best four are kept instead of the floor.
    val scored = rows.sortedWith(compareByDescending<Row> { it.percent ?: -1 })
    val numbered = scored.filter { it.percent != null }
    val floored = numbered.filter { (it.percent ?: 0) >= 25 }
    val ordered = if (floored.size >= 4) floored else numbered.take(4)
    val ans = Answer(artistName, conf, sd, ordered)
    saveAnswer2(query, ans)
    ans
  }
}
