package com.melodia.net

/**
 * Real providers wrapped for [RecognitionOrchestrator].
 *
 * Each adapter stays thin on purpose: it decides whether it can answer a given ask, calls the
 * existing networking code, and turns the result into a [Hit]. Anything it cannot answer it returns
 * as null; anything that breaks it lets the exception out, because the orchestrator treats a thrown
 * error differently from a miss.
 */

/** Answers a shared link (YouTube, Spotify, Deezer, iTunes, SoundCloud, TikTok) with artist and title. */
class CatalogLinkProvider : RecognitionProvider {
  override val name = "catalog-link"

  override fun handles(ask: Ask): Boolean = ask.kind == Ask.Kind.LINK && Catalog.isLink(ask.text)

  override fun identify(ask: Ask): Hit? {
    val song = Catalog.resolve(ask.text) ?: return null
    if (song.title.isBlank()) return null
    return Hit(artist = song.artist, title = song.title, source = name, score = 1.0)
  }
}

/** Answers a typed phrase by looking for the closest catalogue match. */
class CatalogTextProvider : RecognitionProvider {
  override val name = "catalog-text"

  override fun handles(ask: Ask): Boolean = ask.kind == Ask.Kind.TEXT && ask.text.isNotBlank()

  override fun identify(ask: Ask): Hit? {
    val song = Catalog.resolve(ask.text) ?: return null
    if (song.title.isBlank()) return null
    return Hit(artist = song.artist, title = song.title, source = name, score = 0.6)
  }
}

/**
 * Answers a local audio file from its fingerprint.
 *
 * When the AcoustID key is empty the provider reports that it cannot handle the ask at all, so the
 * orchestrator skips it instead of recording a failure. That keeps the circuit breaker clean and
 * lets the app say "not configured" rather than "no such song".
 */
class AcoustIdProvider(private val key: String = com.melodia.BuildConfig.ACOUSTID_KEY) : RecognitionProvider {
  override val name = "acoustid"

  val configured: Boolean get() = key.isNotBlank()

  override fun handles(ask: Ask): Boolean =
    configured && ask.kind == Ask.Kind.AUDIO && !ask.fingerprint.isNullOrBlank()

  override fun identify(ask: Ask): Hit? {
    val fp = ask.fingerprint ?: return null
    val match = Fingerprint.lookup(fp, ask.durationSeconds) ?: return null
    val (artist, title) = match
    if (title.isBlank()) return null
    return Hit(artist = artist, title = title, source = name, score = 0.9)
  }
}

/** The provider set the app runs with, in priority order: free and keyless first. */
object Recognition {
  fun providers(): List<RecognitionProvider> = listOf(
    CatalogLinkProvider(),
    FileNameProvider(),
    AcoustIdProvider(), // disabled until a key exists; it reports that it cannot handle the ask
    CatalogTextProvider(),
    ITunesProvider(),
    MusicBrainzProvider()
  )

  fun orchestrator(log: (String) -> Unit = {}): RecognitionOrchestrator =
    RecognitionOrchestrator(providers = providers(), log = log)
}
