package com.melodia

import com.melodia.net.Fingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Shaped like a live AcoustID lookup response. */
class FingerprintParseTest {

    private val ok = """
    {"status":"ok","results":[
      {"id":"b1c2","score":0.31,"recordings":[{"title":"Wrong Song","artists":[{"name":"Nobody"}]}]},
      {"id":"a9f1","score":0.94,"recordings":[{"title":"Get Lucky","artists":[{"name":"Daft Punk"}]}]}
    ]}
    """.trimIndent()

    private val low = """{"status":"ok","results":[{"id":"x","score":0.12,"recordings":[{"title":"Get Lucky","artists":[{"name":"Daft Punk"}]}]}]}"""
    private val error = """{"status":"error","error":{"code":4,"message":"invalid API key"}}"""

    @Test fun picksTheHighestScoringRecording() {
        val hit = Fingerprint.parseLookup(ok)!!
        assertEquals("Daft Punk", hit.first)
        assertEquals("Get Lucky", hit.second)
    }

    @Test fun aLowScoreIsNotAMatch() { assertNull(Fingerprint.parseLookup(low)) }

    @Test fun anErrorResponseIsNotAMatch() { assertNull(Fingerprint.parseLookup(error)) }
}
