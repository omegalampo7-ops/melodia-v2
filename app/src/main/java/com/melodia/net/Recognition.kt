package com.melodia.net

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** What the user gave us, normalised: a link, a typed phrase, or a local file's fingerprint. */
data class Ask(
  val kind: Kind,
  val text: String = "",
  val fingerprint: String? = null,
  val durationSeconds: Int = 0,
  /** Display name of a picked file, read on the phone. Used only when the file carries no tags. */
  val fileName: String? = null
) {
  enum class Kind { LINK, TEXT, AUDIO }
  /** Cache and de-duplication key: the same ask must not be sent twice. */
  fun key(): String = when (kind) {
    Kind.AUDIO -> "audio:" + (fingerprint ?: fileName ?: "").hashCode() + ":" + durationSeconds
    Kind.LINK -> "link:" + text.trim().lowercase()
    Kind.TEXT -> "text:" + text.trim().lowercase()
  }
}

/** One identification, with the provider that produced it and how sure it is. */
data class Hit(val artist: String, val title: String, val source: String, val score: Double)

/**
 * A recognition engine. Each one answers only for the kinds of input it can handle, returns null
 * when it genuinely found nothing, and throws when it failed to answer at all. That difference
 * matters: a timeout is not proof that the song does not exist.
 */
interface RecognitionProvider {
  val name: String
  fun handles(ask: Ask): Boolean
  fun identify(ask: Ask): Hit?
}

/** What the orchestrator decided, including what it tried, so the app can be honest with the user. */
data class Outcome(
  val hit: Hit?,
  val tried: List<String>,
  val timedOut: List<String>,
  val failed: List<String>,
  val fromCache: Boolean
) {
  /** True when every provider that could answer did answer and none of them matched. */
  val nothingFound: Boolean get() = hit == null && timedOut.isEmpty() && failed.isEmpty()
}

/** Opens after [threshold] failures in a row and stays open for [cooldownMs]. */
class CircuitBreaker(private val threshold: Int = 3, private val cooldownMs: Long = 60_000L,
                     private val clock: () -> Long = { System.currentTimeMillis() }) {
  private val failures = HashMap<String, Int>()
  private val openedAt = HashMap<String, Long>()

  fun isOpen(name: String): Boolean {
    val t = openedAt[name] ?: return false
    if (clock() - t >= cooldownMs) { openedAt.remove(name); failures[name] = 0; return false }
    return true
  }

  fun recordSuccess(name: String) { failures.remove(name); openedAt.remove(name) }

  fun recordFailure(name: String) {
    val n = (failures[name] ?: 0) + 1
    failures[name] = n
    if (n >= threshold) openedAt[name] = clock()
  }
}

/**
 * Runs the providers in priority order with a per-provider timeout, falls back to the next one when
 * a provider finds nothing or fails, and never turns a timeout into "no such song".
 */
class RecognitionOrchestrator(
  private val providers: List<RecognitionProvider>,
  private val perProviderTimeoutMs: Long = 6_000L,
  private val cacheTtlMs: Long = 10 * 60_000L,
  private val breaker: CircuitBreaker = CircuitBreaker(),
  private val clock: () -> Long = { System.currentTimeMillis() },
  private val log: (String) -> Unit = {}
) {
  private class Entry(val outcome: Outcome, val at: Long)
  private val cache = HashMap<String, Entry>()
  private val pool = Executors.newCachedThreadPool { r -> Thread(r, "recognition").apply { isDaemon = true } }

  fun identify(ask: Ask): Outcome {
    val key = ask.key()
    cache[key]?.let { e -> if (clock() - e.at < cacheTtlMs) return e.outcome.copy(fromCache = true) }

    val tried = ArrayList<String>()
    val timedOut = ArrayList<String>()
    val failed = ArrayList<String>()
    var hit: Hit? = null

    for (p in providers) {
      if (!p.handles(ask)) continue
      if (breaker.isOpen(p.name)) { log("recognition skip=" + p.name + " reason=circuit-open"); continue }
      tried.add(p.name)
      val task: Future<Hit?> = pool.submit(Callable { p.identify(ask) })
      try {
        val h = task.get(perProviderTimeoutMs, TimeUnit.MILLISECONDS)
        if (h != null && h.title.isNotBlank()) {
          breaker.recordSuccess(p.name)
          hit = h
          log("recognition hit=" + p.name + " score=" + h.score + " key=" + key)
          break
        }
        breaker.recordSuccess(p.name)
        log("recognition miss=" + p.name + " key=" + key)
      } catch (e: TimeoutException) {
        task.cancel(true)
        timedOut.add(p.name)
        breaker.recordFailure(p.name)
        log("recognition timeout=" + p.name + " ms=" + perProviderTimeoutMs + " key=" + key)
      } catch (e: Exception) {
        failed.add(p.name)
        breaker.recordFailure(p.name)
        log("recognition error=" + p.name + " " + (e.message ?: e.javaClass.simpleName) + " key=" + key)
      }
    }

    val outcome = Outcome(hit, tried, timedOut, failed, fromCache = false)
    // Only a settled answer is cached. A timeout may become a match in ten seconds, so it is not kept.
    if (outcome.nothingFound || hit != null) cache[key] = Entry(outcome, clock())
    return outcome
  }

  fun clearCache() { cache.clear() }
}
