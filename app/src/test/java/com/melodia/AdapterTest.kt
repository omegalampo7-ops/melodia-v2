package com.melodia

import com.melodia.net.AcoustIdProvider
import com.melodia.net.Ask
import com.melodia.net.CatalogLinkProvider
import com.melodia.net.CatalogTextProvider
import com.melodia.net.Recognition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The adapters decide what each provider is allowed to answer, so those decisions are tested here. */
class AdapterTest {

  @Test
  fun linkProviderTakesLinksOnly() {
    val p = CatalogLinkProvider()
    assertTrue(p.handles(Ask(Ask.Kind.LINK, text = "https://open.spotify.com/track/abc")))
    assertFalse(p.handles(Ask(Ask.Kind.TEXT, text = "amr diab tamally maak")))
    assertFalse(p.handles(Ask(Ask.Kind.AUDIO, fingerprint = "AQADtE", durationSeconds = 200)))
  }

  @Test
  fun textProviderTakesWordsOnly() {
    val p = CatalogTextProvider()
    assertTrue(p.handles(Ask(Ask.Kind.TEXT, text = "amr diab")))
    assertFalse(p.handles(Ask(Ask.Kind.TEXT, text = "   ")))
    assertFalse(p.handles(Ask(Ask.Kind.LINK, text = "https://youtu.be/x")))
  }

  @Test
  fun acoustidWithoutKeyAnswersNothing() {
    val p = AcoustIdProvider(key = "")
    assertFalse(p.configured)
    assertFalse(p.handles(Ask(Ask.Kind.AUDIO, fingerprint = "AQADtE", durationSeconds = 200)))
  }

  @Test
  fun acoustidWithKeyTakesAudioOnly() {
    val p = AcoustIdProvider(key = "test-key")
    assertTrue(p.configured)
    assertTrue(p.handles(Ask(Ask.Kind.AUDIO, fingerprint = "AQADtE", durationSeconds = 200)))
    assertFalse(p.handles(Ask(Ask.Kind.AUDIO, fingerprint = null, durationSeconds = 200)))
    assertFalse(p.handles(Ask(Ask.Kind.LINK, text = "https://youtu.be/x")))
  }

  @Test
  fun defaultProvidersRunInPriorityOrder() {
    assertEquals(
      listOf("catalog-link", "file-name", "acoustid", "catalog-text", "itunes", "musicbrainz"),
      Recognition.providers().map { it.name }
    )
  }
}
