package com.melodia

import com.melodia.net.Ask
import com.melodia.net.CircuitBreaker
import com.melodia.net.Hit
import com.melodia.net.RecognitionOrchestrator
import com.melodia.net.RecognitionProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OrchestratorTest {

    private fun provider(name: String, answer: Hit?, delayMs: Long = 0, boom: Boolean = false) =
        object : RecognitionProvider {
            override val name = name
            override fun handles(ask: Ask) = true
            override fun identify(ask: Ask): Hit? {
                if (delayMs > 0) Thread.sleep(delayMs)
                if (boom) throw IllegalStateException("boom")
                return answer
            }
        }

    private val song = Hit("Daft Punk", "Get Lucky", "second", 0.9)
    private val ask = Ask(Ask.Kind.TEXT, "get lucky")

    @Test fun fallsBackToTheNextProviderWhenTheFirstFindsNothing() {
        val o = RecognitionOrchestrator(listOf(provider("first", null), provider("second", song)))
        val r = o.identify(ask)
        assertEquals("second", r.hit!!.source)
        assertEquals(listOf("first", "second"), r.tried)
    }

    @Test fun aTimeoutIsNotReportedAsNoMatch() {
        val o = RecognitionOrchestrator(
            listOf(provider("slow", song, delayMs = 400), provider("second", song)),
            perProviderTimeoutMs = 80
        )
        val r = o.identify(ask)
        assertEquals(listOf("slow"), r.timedOut)
        assertEquals("second", r.hit!!.source)
        assertTrue(!r.nothingFound)
    }

    @Test fun anErrorFallsThroughAndIsRecorded() {
        val o = RecognitionOrchestrator(listOf(provider("broken", null, boom = true), provider("second", song)))
        val r = o.identify(ask)
        assertEquals(listOf("broken"), r.failed)
        assertEquals("second", r.hit!!.source)
    }

    @Test fun nothingFoundIsOnlyClaimedWhenEveryProviderAnswered() {
        val o = RecognitionOrchestrator(listOf(provider("a", null), provider("b", null)))
        assertTrue(o.identify(ask).nothingFound)
    }

    @Test fun theBreakerSkipsAProviderThatKeepsFailing() {
        val broken = provider("broken", null, boom = true)
        val o = RecognitionOrchestrator(listOf(broken, provider("second", song)),
            breaker = CircuitBreaker(threshold = 2))
        o.identify(Ask(Ask.Kind.TEXT, "one"))
        o.identify(Ask(Ask.Kind.TEXT, "two"))
        val third = o.identify(Ask(Ask.Kind.TEXT, "three"))
        assertTrue(!third.tried.contains("broken"))
        assertEquals("second", third.hit!!.source)
    }

    @Test fun theSameAskIsAnsweredFromCache() {
        var calls = 0
        val counting = object : RecognitionProvider {
            override val name = "counting"
            override fun handles(ask: Ask) = true
            override fun identify(ask: Ask): Hit? { calls++; return song }
        }
        val o = RecognitionOrchestrator(listOf(counting))
        o.identify(ask)
        val again = o.identify(ask)
        assertEquals(1, calls)
        assertTrue(again.fromCache)
        assertNotNull(again.hit)
    }

    @Test fun aDifferentAskIsNotServedFromCache() {
        val o = RecognitionOrchestrator(listOf(provider("a", song)))
        val first = o.identify(Ask(Ask.Kind.TEXT, "x"))
        val second = o.identify(Ask(Ask.Kind.TEXT, "y"))
        assertTrue(!first.fromCache)
        assertTrue(!second.fromCache)
    }
}
