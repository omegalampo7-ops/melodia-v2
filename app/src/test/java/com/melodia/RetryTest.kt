package com.melodia

import com.melodia.net.Hit
import com.melodia.net.Retry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The guard around the only place recognition touches the search screen: a search that answered is
 * never re-run, so its rows and their order cannot change.
 */
class RetryTest {

  @Test
  fun aSearchThatAnsweredIsNeverRetried() {
    val guess = Hit("Amr Diab", "Tamally Maak", "itunes", 0.7)
    assertNull(Retry.query("عمرو دياب", answerFound = true, guessed = guess))
  }

  @Test
  fun anEmptySearchIsRetriedWithTheGuess() {
    val guess = Hit("Amr Diab", "Tamally Maak", "itunes", 0.7)
    assertEquals("Amr Diab Tamally Maak", Retry.query("طملي معك", answerFound = false, guessed = guess))
  }

  @Test
  fun anArtistlessGuessStillGivesAQuery() {
    assertEquals("Tamally Maak", Retry.query("x", answerFound = false, guessed = Hit("", "Tamally Maak", "musicbrainz", 0.6)))
  }

  @Test
  fun noGuessMeansNoRetry() {
    assertNull(Retry.query("anything", answerFound = false, guessed = null))
    assertNull(Retry.query("anything", answerFound = false, guessed = Hit("Amr Diab", "  ", "itunes", 0.7)))
  }

  @Test
  fun anIdenticalPhraseIsNotSentTwice() {
    val guess = Hit("Amr Diab", "Tamally Maak", "itunes", 0.7)
    assertNull(Retry.query("Amr Diab Tamally Maak", answerFound = false, guessed = guess))
    assertNull(Retry.query("amr diab tamally maak", answerFound = false, guessed = guess))
  }
}
