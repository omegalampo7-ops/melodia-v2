package com.melodia

import com.melodia.net.Catalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The parts of link resolution that must not depend on the network. */
class LinkResolveTest {

    @Test fun aYoutubeTitleIsSplitIntoArtistAndSong() {
        val (artist, title) = Catalog.splitArtistTitle("Daft Punk - Get Lucky (Official Audio) ft. Pharrell Williams")
        assertEquals("Daft Punk", artist)
        assertEquals("Get Lucky", title)
    }

    @Test fun bracketsAndFeaturesAreStripped() {
        val (_, title) = Catalog.splitArtistTitle("Amr Diab - Tamally Maak [Official Music Video]")
        assertEquals("Tamally Maak", title)
    }

    @Test fun aTitleWithoutADashStaysWhole() {
        val (artist, title) = Catalog.splitArtistTitle("Get Lucky")
        assertNull(artist)
        assertEquals("Get Lucky", title)
    }

    @Test fun aLinkSlugBecomesASearchPhrase() {
        assertEquals("say my name feat zyra", Catalog.slugQuery("https://soundcloud.com/odesza/say-my-name-feat-zyra"))
    }

    @Test fun aSearchPhraseIsNotALink() {
        assertTrue(!Catalog.isLink("tamally maak amr diab"))
        assertTrue(Catalog.isLink("https://youtu.be/5NV6Rdv1a3I"))
    }
}
