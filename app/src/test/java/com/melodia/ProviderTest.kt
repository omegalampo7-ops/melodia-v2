package com.melodia

import com.melodia.net.Ask
import com.melodia.net.FileName
import com.melodia.net.FileNameProvider
import com.melodia.net.ITunesProvider
import com.melodia.net.MusicBrainzProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The free, keyless providers: what they accept and what they make of a real payload. */
class ProviderTest {

  @Test
  fun fileNameReadsArtistAndTitle() {
    assertEquals("Amr Diab" to "Tamally Maak", FileName.parse("Amr Diab - Tamally Maak.mp3"))
    assertEquals("Amr Diab" to "Tamally Maak", FileName.parse("Amr_Diab_-_Tamally_Maak.mp3"))
    assertEquals("" to "Get Lucky", FileName.parse("Get Lucky (Official Audio).mp3"))
  }

  @Test
  fun fileNameRefusesJunk() {
    assertNull(FileName.parse("track01.mp3"))
    assertNull(FileName.parse("audio_2024_11_02.m4a"))
    assertNull(FileName.parse("recording.wav"))
    assertNull(FileName.parse("20241102.mp3"))
    assertNull(FileName.parse(null))
  }

  @Test
  fun fileNameProviderTakesAudioWithANameOnly() {
    val p = FileNameProvider()
    assertTrue(p.handles(Ask(Ask.Kind.AUDIO, fileName = "Amr Diab - Tamally Maak.mp3")))
    assertFalse(p.handles(Ask(Ask.Kind.AUDIO, fileName = null)))
    assertFalse(p.handles(Ask(Ask.Kind.TEXT, text = "amr diab")))
    assertEquals("file-name", p.identify(Ask(Ask.Kind.AUDIO, fileName = "Amr Diab - Tamally Maak.mp3"))?.source)
  }

  @Test
  fun musicBrainzParsesARealResponse() {
    val body = """{"created":"2026-12-04T10:00:00.000Z","count":2,"offset":0,"recordings":[
      {"id":"abc","score":100,"title":"Tamally Maak","length":240000,
       "artist-credit":[{"name":"Amr Diab","artist":{"id":"x","name":"Amr Diab"}}]},
      {"id":"def","score":90,"title":"Tamally Maak (Live)","artist-credit":[{"name":"Amr Diab"}]}]}"""
    val (artist, title) = MusicBrainzProvider().parse(body)!!
    assertEquals("Amr Diab", artist)
    assertEquals("Tamally Maak", title)
  }

  @Test
  fun musicBrainzParsesAnEmptyResponseAsNoMatch() {
    assertNull(MusicBrainzProvider().parse("""{"count":0,"recordings":[]}"""))
    assertNull(MusicBrainzProvider().parse("not json"))
  }

  @Test
  fun textProvidersTakeWordsOnly() {
    for (p in listOf(ITunesProvider(), MusicBrainzProvider())) {
      assertTrue(p.handles(Ask(Ask.Kind.TEXT, text = "amr diab tamally maak")))
      assertFalse(p.handles(Ask(Ask.Kind.TEXT, text = "  ")))
      assertFalse(p.handles(Ask(Ask.Kind.LINK, text = "https://youtu.be/x")))
    }
  }
}
