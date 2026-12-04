package com.melodia.net

import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder

data class Track(
  val id: Long,
  val title: String,
  val artist: String,
  val cover: String?,
  val preview: String?,
  val link: String?,
  val bpm: Double? = null,
  val rank: Int = 0
)

/**
 * Everything this app knows comes from Deezer's free public catalogue.
 * No audio and no file on the phone is ever read, uploaded or shown.
 */
object Deezer {

  private const val UA = "Melodia/1.0 (Android)"

  fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

  private fun get(url: String, timeoutMs: Int = 12000): String {
    val c = URL(url).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = timeoutMs
    c.readTimeout = timeoutMs
    c.setRequestProperty("User-Agent", UA)
    try {
      if (c.responseCode !in 200..299) throw IllegalStateException("http " + c.responseCode)
      return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally {
      c.disconnect()
    }
  }

  fun bytes(url: String, timeoutMs: Int = 20000): ByteArray {
    val c = URL(url).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = timeoutMs
    c.readTimeout = timeoutMs
    c.setRequestProperty("User-Agent", UA)
    try {
      if (c.responseCode !in 200..299) throw IllegalStateException("http " + c.responseCode)
      return c.inputStream.use { it.readBytes() }
    } finally {
      c.disconnect()
    }
  }

  private fun parseTracks(json: String): List<Track> {
    val root = JSONObject(json)
    val arr = root.optJSONArray("data") ?: return emptyList()
    val out = ArrayList<Track>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val preview = o.optString("preview").ifBlank { null }
      if (preview == null) continue
      val album = o.optJSONObject("album")
      out.add(
        Track(
          id = o.optLong("id", 0),
          title = o.optString("title").trim(),
          artist = o.optJSONObject("artist")?.optString("name")?.trim() ?: "",
          cover = album?.optString("cover_medium")?.ifBlank { null }
            ?: album?.optString("cover_big")?.ifBlank { null },
          preview = preview,
          // Some catalogue endpoints omit the link field; the track page is canonical and known.
          link = o.optString("link").ifBlank {
            val tid = o.optLong("id", 0)
            if (tid > 0) "https://www.deezer.com/track/" + tid else null
          },
          bpm = o.optDouble("bpm", 0.0).takeIf { it > 0 },
          rank = o.optInt("rank", 0)
        )
      )
    }
    return out
  }

  fun search(query: String, limit: Int = 25): List<Track> {
    val json = get("https://api.deezer.com/search?q=" + enc(query) + "&limit=" + limit)
    return parseTracks(json)
  }

  /** The exact artist behind a track. /artist/{trackId}/... returns nothing, so never use a track id as an artist id. */
  fun artistIdOfTrack(trackId: Long): Long = runCatching {
    val o = JSONObject(get("https://api.deezer.com/track/" + trackId))
    o.optJSONObject("artist")?.optLong("id", 0) ?: 0L
  }.getOrDefault(0L)

  fun artistIdByName(name: String): Long = runCatching {
    val o = JSONObject(get("https://api.deezer.com/search?q=" + enc(name) + "&limit=1"))
    o.optJSONArray("data")?.optJSONObject(0)?.optJSONObject("artist")?.optLong("id", 0) ?: 0L
  }.getOrDefault(0L)

  /**
   * The seed's own album. An obscure Arabic artist can come back from the artist endpoints with
   * nothing at all while its tracks exist on the album, so this is the last thing tried before
   * the screen is allowed to say there is nothing.
   */
  fun albumTracksOf(trackId: Long, limit: Int = 25): List<Track> = runCatching {
    val albumId = JSONObject(get("https://api.deezer.com/track/" + trackId))
      .optJSONObject("album")?.optLong("id", 0) ?: 0L
    if (albumId <= 0) emptyList()
    else parseTracks(get("https://api.deezer.com/album/" + albumId + "/tracks?limit=" + limit))
  }.getOrDefault(emptyList())

  /**
   * More of the artist's own tracks, from the albums. The top list is short for most Arabic
   * artists (two or three songs), and the radio that fills the rest of a list belongs to other
   * artists, so without this the third and fourth rows are always strangers.
   */
  fun artistAlbumTracks(artistId: Long, maxAlbums: Int = 3, perAlbum: Int = 25): List<Track> = runCatching {
    val arr = JSONObject(get("https://api.deezer.com/artist/" + artistId + "/albums?limit=" + maxAlbums))
      .optJSONArray("data") ?: return emptyList()
    val out = ArrayList<Track>()
    for (i in 0 until arr.length()) {
      val albumId = arr.optJSONObject(i)?.optLong("id", 0) ?: 0L
      if (albumId <= 0) continue
      out += parseTracks(get("https://api.deezer.com/album/" + albumId + "/tracks?limit=" + perAlbum))
    }
    out.distinctBy { it.id }
  }.getOrDefault(emptyList())

  fun radio(artistId: Long, limit: Int = 40): List<Track> =
    runCatching { parseTracks(get("https://api.deezer.com/artist/$artistId/radio?limit=$limit")) }.getOrDefault(emptyList())

  fun artistTop(artistId: Long, limit: Int = 6): List<Track> =
    runCatching { parseTracks(get("https://api.deezer.com/artist/$artistId/top?limit=$limit")) }.getOrDefault(emptyList())

  fun relatedArtistIds(artistId: Long, limit: Int = 10): List<Long> = runCatching {
    val arr = JSONObject(get("https://api.deezer.com/artist/$artistId/related?limit=$limit")).optJSONArray("data")
      ?: return emptyList()
    (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.optLong("id", 0)?.takeIf { it > 0 } }
  }.getOrDefault(emptyList())

  fun bpmOf(trackId: Long): Double = runCatching {
    JSONObject(get("https://api.deezer.com/track/" + trackId)).optDouble("bpm", 0.0)
  }.getOrDefault(0.0)

  /** A pasted YouTube or Spotify link becomes a title + artist, so the catalogue can be searched. */
  fun titleFromLink(link: String): String? = runCatching {
    val url = when {
      link.contains("youtu") -> "https://www.youtube.com/oembed?format=json&url=" + enc(link)
      link.contains("spotify") -> "https://open.spotify.com/oembed?url=" + enc(link)
      else -> return null
    }
    JSONObject(get(url)).optString("title").ifBlank { null }
  }.getOrNull()

  fun looksLikeLink(text: String): Boolean =
    text.startsWith("http") || text.contains("youtu.be/") || text.contains("open.spotify.com/")

  data class ArtistHit(val id: Long, val name: String, val fans: Int)

  fun searchArtist(query: String, limit: Int = 10): List<ArtistHit> = runCatching {
    val o = JSONObject(get("https://api.deezer.com/search/artist?q=" + enc(query) + "&limit=" + limit))
    val arr = o.optJSONArray("data") ?: return emptyList()
    (0 until arr.length()).mapNotNull { i ->
      val a = arr.optJSONObject(i) ?: return@mapNotNull null
      ArtistHit(a.optLong("id", 0), a.optString("name"), a.optInt("nb_fan", 0))
    }
  }.getOrDefault(emptyList())

  /** bpm, release year and genres as the catalogue returns them; zero or empty when it does not. */
  fun facts(t: Track): Percent.Fact = runCatching {
    val o = JSONObject(get("https://api.deezer.com/track/" + t.id))
    val bpm = o.optInt("bpm", 0)
    val year = o.optString("release_date", "").take(4).toIntOrNull() ?: 0
    val albumId = o.optJSONObject("album")?.optLong("id", 0) ?: 0L
    val genres = if (albumId > 0) runCatching {
      val g = JSONObject(get("https://api.deezer.com/album/" + albumId)).optJSONObject("genres")
        ?.optJSONArray("data") ?: return@runCatching emptyList<String>()
      (0 until g.length()).mapNotNull { g.optJSONObject(it)?.optString("name") }
    }.getOrDefault(emptyList()) else emptyList()
    Percent.Fact(bpm, year, genres)
  }.getOrDefault(Percent.Fact(0, 0, emptyList()))
}
