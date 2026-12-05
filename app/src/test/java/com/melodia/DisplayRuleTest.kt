package com.melodia

import com.melodia.net.Display
import com.melodia.net.Similar
import com.melodia.net.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three display rules, on synthetic rows so the test does not depend on any audio. */
class DisplayRuleTest {

    private fun row(artist: String, title: String, percent: Int?, id: Long = 0) =
        Similar.Row(Track(id, title, artist, null, null, null), percent, "")

    @Test
    fun orderFollowsTheShownPercent() {
        val rows = listOf(row("A", "a1", 40), row("B", "b1", 91), row("C", "c1", 62))
        assertEquals(listOf(91, 62, 40), Display.rows(rows).map { it.percent })
    }

    @Test
    fun oneSlotPerArtistWhenEnoughArtistsSurvive() {
        val rows = listOf(
            row("Imagine Dragons", "Believer", 96),
            row("Imagine Dragons", "Thunder", 88),
            row("Imagine Dragons", "Natural", 84),
            row("Billie Eilish", "bad guy", 70),
            row("Ed Sheeran", "Shape of You", 55),
            row("Nirvana", "Smells Like Teen Spirit", 51)
        )
        val out = Display.rows(rows)
        assertEquals(4, out.size)
        assertEquals(listOf("Believer", "bad guy", "Shape of You", "Smells Like Teen Spirit"), out.map { it.track.title })
    }

    @Test
    fun repeatsAreKeptWhenTooFewArtistsSurvive() {
        val rows = listOf(
            row("Imagine Dragons", "Believer", 96),
            row("Imagine Dragons", "Thunder", 88),
            row("Billie Eilish", "bad guy", 70),
            row("Imagine Dragons", "Natural", 64)
        )
        val out = Display.rows(rows)
        assertEquals(4, out.size)
        assertEquals(3, out.count { it.track.artist == "Imagine Dragons" })
    }

    @Test
    fun floorCutsLowRowsWhileFourSurvive() {
        val rows = listOf(row("A", "a", 80), row("B", "b", 60), row("C", "c", 40), row("D", "d", 26), row("E", "e", 11))
        assertEquals(listOf(80, 60, 40, 26), Display.rows(rows).map { it.percent })
    }

    @Test
    fun floorDoesNotShrinkTheListBelowFour() {
        val rows = listOf(row("A", "a", 30), row("B", "b", 20), row("C", "c", 12), row("D", "d", 5))
        assertEquals(4, Display.rows(rows).size)
    }

    @Test
    fun neverMoreThanSix() {
        val rows = (1..10).map { row("Artist$it", "t$it", 90 - it) }
        assertTrue(Display.rows(rows).size <= 6)
    }
}
