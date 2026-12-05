package com.melodia.net

/**
 * Providers that cost nothing and need no account, no API key and no registration.
 *
 * These are what the app leans on now: the local file name for a picked file, and three public
 * catalogues for a typed phrase. AcoustID stays in the code but disabled until a key exists, so no
 * feature here depends on the user signing up for anything.
 */

private fun getJson(url: String, timeoutMs: Int = 8000, userAgent: String = "Melodia/1.0 (Android)"): String? =
  runCatching {
    val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
    c.connectTimeout = timeoutMs
    c.readTimeout = timeoutMs
    c.setRequestProperty("User-Agent", userAgent)
    c.setRequestProperty("Accept", "application/json")
    try {
      if (c.responseCode !in 200..299) null
      else c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
    } finally { c.disconnect() }
  }.getOrNull()

/**
 * Reads artist and title out of a picked file's name, entirely on the phone.
 *
 * "Amr Diab - Tamally Maak.mp3" answers. "track01.mp3", "audio_2024_11_02" and "recording" do not:
 * searching a name like that returns junk, and junk on screen is worse than an honest "I don't know".
 */
object FileName {
  private val filler = setOf(
    "track", "audio", "recording", "voice", "new", "untitled", "song", "music",
    "download", "file", "copy", "final", "mp3", "m4a", "wav", "unknown", "artist"
  )

  fun parse(rawName: String?): Pair<String, String>? {
    val name = rawName?.substringBeforeLast('.')?.replace('_', ' ')?.trim() ?: return null
    if (name.length < 3) return null
    val (artist, title) = Catalog.splitArtistTitle(name)
    val t = title?.trim().orEmpty()
    if (t.length < 2) return null
    // A name built only from filler words and numbers ("track01", "audio 2024 11 02") is not a song.
    val words = t.lowercase().replace(Regex("[^\\p{L} ]"), " ").split(' ').filter { it.isNotBlank() }
    if (words.none { it !in filler }) return null
    return (artist.orEmpty() to t)
  }
}

/** Answers a picked file that carries no tags, using only its name. No network at all. */
class FileNameProvider : RecognitionProvider {
  override val name = "file-name"

  override fun handles(ask: Ask): Boolean = ask.kind == Ask.Kind.AUDIO && !ask.fileName.isNullOrBlank()

  override fun identify(ask: Ask): Hit? {
    val (artist, title) = FileName.parse(ask.fileName) ?: return null
    return Hit(artist = artist, title = title, source = name, score = 0.75)
  }
}

/** iTunes Search. Public, free, no key, no account. */
class ITunesProvider : RecognitionProvider {
  override val name = "itunes"

  override fun handles(ask: Ask): Boolean = ask.kind == Ask.Kind.TEXT && ask.text.isNotBlank()

  override fun identify(ask: Ask): Hit? {
    val url = "https://itunes.apple.com/search?term=" + Deezer.enc(ask.text.trim()) + "&entity=song&limit=3"
    val body = getJson(url) ?: return null
    val song = Catalog.parseITunes(body).firstOrNull() ?: return null
    if (song.title.isBlank()) return null
    return Hit(artist = song.artist, title = song.title, source = name, score = 0.7)
  }
}

/**
 * MusicBrainz recording search. Free and keyless; it asks for a real User-Agent and at most one
 * request a second, which the orchestrator's single attempt per search respects.
 */
class MusicBrainzProvider : RecognitionProvider {
  override val name = "musicbrainz"

  override fun handles(ask: Ask): Boolean = ask.kind == Ask.Kind.TEXT && ask.text.isNotBlank()

  override fun identify(ask: Ask): Hit? {
    val url = "https://musicbrainz.org/ws/2/recording?query=" + Deezer.enc(ask.text.trim()) + "&fmt=json&limit=3"
    val body = getJson(url, userAgent = "Melodia/2.0 ( https://github.com/omegalampo7-ops/melodia-v2 )") ?: return null
    val (artist, title) = parse(body) ?: return null
    return Hit(artist = artist, title = title, source = name, score = 0.65)
  }

  /** Split out so a captured response can be tested without the network. */
  fun parse(body: String): Pair<String, String>? = runCatching {
    val j = org.json.JSONObject(body)
    val recs = j.optJSONArray("recordings") ?: return null
    for (i in 0 until recs.length()) {
      val r = recs.optJSONObject(i) ?: continue
      val title = r.optString("title").trim()
      if (title.isBlank()) continue
      val credit = r.optJSONArray("artist-credit")
      val artist = if (credit != null && credit.length() > 0)
        credit.optJSONObject(0)?.optString("name").orEmpty().trim() else ""
      return artist to title
    }
    null
  }.getOrNull()
}
