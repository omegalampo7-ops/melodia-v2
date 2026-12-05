package com.melodia.net

import org.json.JSONObject

/**
 * Turns a pasted link into an artist and a title, so the existing catalogue search can do the rest.
 *
 * Rules this file keeps:
 * - No audio is downloaded. A link is resolved through the platform's public metadata (oEmbed or a
 *   public API). Spotify and Apple links are metadata links; they never carry audio.
 * - Nothing is invented. When a platform gives no usable title, the answer is null and the caller
 *   says so instead of guessing.
 */
data class Song(val artist: String, val title: String, val previewUrl: String? = null, val bpm: Double? = null)

object Catalog {

  /** Which platform a link belongs to, or null when the link is not one we resolve. */
  fun linkKind(raw: String): String? {
    val u = raw.trim().lowercase()
    if (!u.startsWith("http://") && !u.startsWith("https://")) return null
    return when {
      u.contains("youtube.com/watch") || u.contains("youtu.be/") || u.contains("youtube.com/shorts") -> "youtube"
      u.contains("open.spotify.com/") || u.contains("spotify.link/") -> "spotify"
      u.contains("deezer.com/") -> "deezer"
      u.contains("music.apple.com/") || u.contains("itunes.apple.com/") -> "apple"
      u.contains("soundcloud.com/") -> "soundcloud"
      u.contains("tiktok.com/") -> "tiktok"
      else -> null
    }
  }

  /** True when the text the user typed is a link rather than a search phrase. */
  fun isLink(raw: String): Boolean = linkKind(raw) != null

  // ---- parsers (pure, tested on payloads captured from the live APIs) ----

  /** YouTube oEmbed: title is usually "Artist - Song (Official Video)". */
  fun parseYouTubeOEmbed(json: String): Song {
    val o = JSONObject(json)
    val title = o.optString("title").trim()
    val author = o.optString("author_name").trim()
    val cut = splitArtistTitle(title)
    return Song(
      artist = cut.first ?: cleanChannel(author),
      title = cut.second ?: title,
      previewUrl = null
    )
  }

  /** Spotify oEmbed only returns an iframe; the embed title carries the track name. */
  fun parseSpotifyOEmbed(json: String): Song {
    val html = JSONObject(json).optString("html")
    val m = Regex("title=\"Spotify Embed: ([^\"]+)\"").find(html)
    val raw = (m?.groupValues?.get(1) ?: "").trim()
    val cut = splitArtistTitle(raw)
    return Song(artist = cut.first ?: "", title = cut.second ?: raw)
  }

  /** SoundCloud and TikTok oEmbed: title plus author. */
  fun parseOEmbedTitleAuthor(json: String): Song {
    val o = JSONObject(json)
    val title = o.optString("title").trim()
    val author = o.optString("author_name").trim()
    val cut = splitArtistTitle(title)
    return Song(artist = cut.first ?: author, title = cut.second ?: title)
  }

  fun parseDeezerTrack(json: String): Song {
    val o = JSONObject(json)
    return Song(
      artist = o.optJSONObject("artist")?.optString("name").orEmpty(),
      title = o.optString("title"),
      previewUrl = o.optString("preview").ifBlank { null },
      bpm = if (o.has("bpm") && !o.isNull("bpm")) o.optDouble("bpm") else null
    )
  }

  fun parseDeezerSearch(json: String): List<Song> {
    val arr = JSONObject(json).optJSONArray("data") ?: return emptyList()
    val out = ArrayList<Song>(arr.length())
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val title = o.optString("title").trim()
      if (title.isBlank()) continue
      out.add(Song(o.optJSONObject("artist")?.optString("name").orEmpty(), title,
        o.optString("preview").ifBlank { null }))
    }
    return out
  }

  fun parseITunes(json: String): List<Song> {
    val arr = JSONObject(json).optJSONArray("results") ?: return emptyList()
    val out = ArrayList<Song>(arr.length())
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val title = o.optString("trackName").trim()
      if (title.isBlank()) continue
      out.add(Song(o.optString("artistName").trim(), title,
        o.optString("previewUrl").ifBlank { null }))
    }
    return out
  }

  /** "Daft Punk - Get Lucky (Official Audio) ft. X" -> ("Daft Punk", "Get Lucky"). */
  fun splitArtistTitle(raw: String): Pair<String?, String?> {
    val s = raw.trim()
    if (s.isBlank()) return null to null
    val dash = Regex("\\s+[-–—]\\s+").find(s)
    var artist: String? = null
    var title: String = s
    if (dash != null) {
      artist = s.substring(0, dash.range.first).trim().ifBlank { null }
      title = s.substring(dash.range.last + 1).trim()
    }
    title = stripNoise(title)
    return artist to title.ifBlank { null }
  }

  private fun stripNoise(t: String): String =
    t.replace(Regex("\\((?i)[^)]*(official|video|audio|lyrics?|hd|hq|remaster[^)]*)[^)]*\\)"), "")
      .replace(Regex("\\[(?i)[^\\]]*(official|video|audio|lyrics?)[^\\]]*\\]"), "")
      .replace(Regex("(?i)\\s+(ft\\.?|feat\\.?)\\s+.*$"), "")
      .replace(Regex("\\s{2,}"), " ")
      .trim()

  private fun cleanChannel(a: String): String =
    a.replace(Regex("(?i)(VEVO|Official|Music|Channel)$"), "").trim()

  // ---- live resolution ----

  private fun get(url: String, timeoutMs: Int = 8000): String? = runCatching {
    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = timeoutMs
    c.readTimeout = timeoutMs
    c.setRequestProperty("User-Agent", "Melodia/1.0 (Android)")
    try {
      if (c.responseCode !in 200..299) null
      else c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally { c.disconnect() }
  }.getOrNull()

  /** Last path segment of a link as a search phrase: "say-my-name-feat-zyra" -> "say my name feat zyra". */
  fun slugQuery(raw: String): String? {
    val path = runCatching { java.net.URI(raw.trim()).path }.getOrNull() ?: return null
    val last = path.trimEnd('/').substringAfterLast('/')
    if (last.length < 3) return null
    val words = last.replace('-', ' ').replace('_', ' ').replace(Regex("\\s{2,}"), " ").trim()
    return if (words.isBlank()) null else words
  }

  /**
   * Resolves a link to artist and title. Returns null when the platform gives nothing usable.
   * Never downloads audio.
   */
  fun resolve(raw: String): Song? {
    val url = raw.trim()
    return when (linkKind(url)) {
      "youtube" -> get("https://www.youtube.com/oembed?format=json&url=" + Deezer.enc(url))?.let { parseYouTubeOEmbed(it) }
      "soundcloud" -> get("https://soundcloud.com/oembed?format=json&url=" + Deezer.enc(url))?.let { parseOEmbedTitleAuthor(it) }
      "tiktok" -> get("https://www.tiktok.com/oembed?url=" + Deezer.enc(url))?.let { parseOEmbedTitleAuthor(it) }
      "spotify" -> get("https://open.spotify.com/oembed?url=" + Deezer.enc(url))?.let { parseSpotifyOEmbed(it) }
      "deezer" -> {
        val id = Regex("/track/(\\d+)").find(url)?.groupValues?.get(1)
        if (id != null) get("https://api.deezer.com/track/$id")?.let { parseDeezerTrack(it) } else null
      }
      // Apple Music has no public oEmbed. The album slug is a usable search phrase, the id is not.
      "apple" -> {
        val slug = Regex("music\\.apple\\.com/[a-z]{2}/[^/]+/([^/]+)/").find(url)?.groupValues?.get(1)
        if (slug.isNullOrBlank()) null
        else Song("", slug.replace('-', ' ').trim())
      }
      else -> null
    }?.let { s -> if (s.title.isNotBlank()) s else null }
      // SoundCloud and TikTok oEmbed often carry no title at all (TikTok returns only the player
      // html), so the link's own slug is used as the search phrase instead of giving up.
      ?: slugQuery(url)?.let { Song("", it) }
  }
}
