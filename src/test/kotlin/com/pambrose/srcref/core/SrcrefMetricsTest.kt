/*
 *   Copyright © 2026 Paul Ambrose (pambrose@mac.com)
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package com.pambrose.srcref.core

import com.pambrose.srcref.ContentCache
import com.pambrose.srcref.ContentCache.CacheContent
import com.pambrose.srcref.ContentCache.Companion.contentCache
import com.pambrose.srcref.ContentCache.Companion.fetchContent
import com.pambrose.srcref.SrcrefMetrics
import com.pambrose.srcref.SrcrefMetrics.FetchOutcome
import com.pambrose.srcref.SrcrefMetrics.ResolutionOutcome
import com.pambrose.srcref.Urls.calcLineNumber
import com.pambrose.srcref.Urls.githubRangeUrl
import com.pambrose.srcref.Urls.githubRedirectUrl
import com.pambrose.srcref.agentStatusText
import com.pambrose.srcref.envOrDefault
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SrcrefMetricsTest : StringSpec() {
  private lateinit var server: EmbeddedServer<*, *>
  private var port = 0
  private val etag = AtomicReference("")
  private val contentType = AtomicReference("text/plain; charset=UTF-8")
  private val slowRequestArrived = AtomicReference<CompletableDeferred<Unit>?>(null)

  private fun MeterRegistry.fetches(outcome: FetchOutcome) =
    get("srcref.github.fetches").tag("outcome", outcome.label).counter().count()

  private fun MeterRegistry.fetchTimerCount(outcome: FetchOutcome) =
    get("srcref.github.fetch.duration").tag("outcome", outcome.label).timer().count()

  private fun MeterRegistry.resolutions(outcome: ResolutionOutcome) =
    get("srcref.resolutions").tag("outcome", outcome.label).counter().count()

  init {
    beforeSpec {
      server =
        embeddedServer(CIO, port = 0) {
          routing {
            get("/file") {
              etag.get().takeIf { it.isNotEmpty() }?.let {
                call.response.header(HttpHeaders.ETag, it)
                if (call.request.headers[HttpHeaders.IfNoneMatch] == it) {
                  call.respondBytes(ByteArray(0), status = HttpStatusCode.NotModified)
                  return@get
                }
              }
              call.respondText("alpha\nbeta\ngamma", ContentType.parse(contentType.get()))
            }
            // What raw.githubusercontent.com returns for a mistyped path
            get("/missing") {
              call.respondText("404: Not Found", ContentType.Text.Plain, HttpStatusCode.NotFound)
            }
            get("/forbidden") {
              call.respondText("Forbidden", ContentType.Text.Plain, HttpStatusCode.Forbidden)
            }
            get("/slow") {
              slowRequestArrived.get()?.complete(Unit)
              delay(30.seconds)
              call.respondText("late")
            }
          }
        }
      server.startSuspend(wait = false)
      port = server.engine.resolvedConnectors().first().port
    }

    afterSpec {
      server.stopSuspend(0, 0)
      SrcrefMetrics.install(SimpleMeterRegistry())
    }

    "all custom srcref meters are pre-registered and exported in Prometheus format" {
      val registry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT)
      val cache = ContentCache()
      SrcrefMetrics(registry, cache)

      val scrape = registry.scrape()
      scrape shouldContain "srcref_resolutions_total{outcome=\"success\"} 0.0"
      scrape shouldContain "srcref_resolutions_total{outcome=\"error\"} 0.0"
      scrape shouldContain "srcref_resolution_duration_seconds_count{outcome=\"success\"} 0"
      scrape shouldContain "srcref_resolution_duration_seconds_count{outcome=\"error\"} 0"
      scrape shouldContain "srcref_regex_duration_seconds_count 0"
      FetchOutcome.entries.forEach { outcome ->
        scrape shouldContain "srcref_github_fetches_total{outcome=\"${outcome.label}\"} 0.0"
        scrape shouldContain "srcref_github_fetch_duration_seconds_count{outcome=\"${outcome.label}\"} 0"
      }
      scrape shouldContain "srcref_cache_entries 0.0"
      scrape shouldContain "srcref_cache_bytes 0.0"
      scrape shouldContain "srcref_cache_evictions_total 0.0"
    }

    "record methods update counters and timers" {
      val registry = SimpleMeterRegistry()
      val cache = ContentCache()
      val metrics = SrcrefMetrics(registry, cache)

      metrics.recordResolution(ResolutionOutcome.SUCCESS, 15.milliseconds)
      metrics.recordResolution(ResolutionOutcome.ERROR, 5.milliseconds)
      metrics.recordRegexMatch(2.milliseconds)
      FetchOutcome.entries.forEach { metrics.recordFetch(it, 10.milliseconds) }
      metrics.recordFetch(FetchOutcome.CACHE_MISS, 25.milliseconds)
      metrics.recordCacheEvictions(0)
      metrics.recordCacheEvictions(-1)
      metrics.recordCacheEvictions(3)

      registry.resolutions(ResolutionOutcome.SUCCESS) shouldBe 1.0
      registry.resolutions(ResolutionOutcome.ERROR) shouldBe 1.0
      registry.get("srcref.resolution.duration").tag("outcome", "success").timer().count() shouldBe 1L
      registry.get("srcref.resolution.duration").tag("outcome", "error").timer().count() shouldBe 1L
      registry.get("srcref.regex.duration").timer().count() shouldBe 1L
      FetchOutcome.entries.filter { it != FetchOutcome.CACHE_MISS }.forEach { outcome ->
        registry.fetches(outcome) shouldBe 1.0
        registry.fetchTimerCount(outcome) shouldBe 1L
      }
      // Each outcome has its own timer, so a slow download isn't averaged in with fast 304 revalidations
      registry.fetches(FetchOutcome.CACHE_MISS) shouldBe 2.0
      registry.fetchTimerCount(FetchOutcome.CACHE_MISS) shouldBe 2L
      registry
        .get("srcref.github.fetch.duration")
        .tag("outcome", FetchOutcome.CACHE_MISS.label)
        .timer()
        .totalTime(TimeUnit.MILLISECONDS) shouldBe 35.0
      registry.get("srcref.cache.evictions").counter().count() shouldBe 3.0
    }

    "cache gauges and evictOverflow track entries, bytes, and LRU evictions" {
      val registry = SimpleMeterRegistry()
      val cache = ContentCache(maxCacheSize = 2)
      SrcrefMetrics.install(registry, cache)

      cache["u1"] = CacheContent(["a"], "e1", 100)
      Thread.sleep(15)
      cache["u2"] = CacheContent(["b"], "e2", 250)
      Thread.sleep(15)
      cache["u3"] = CacheContent(["c"], "e3", 400)

      registry.get("srcref.cache.entries").gauge().value() shouldBe 3.0
      registry.get("srcref.cache.bytes").gauge().value() shouldBe 750.0

      val evicted = cache.evictOverflow()
      evicted shouldBe 1
      cache["u1"] shouldBe null
      registry.get("srcref.cache.entries").gauge().value() shouldBe 2.0
      registry.get("srcref.cache.bytes").gauge().value() shouldBe 650.0
      registry.get("srcref.cache.evictions").counter().count() shouldBe 1.0

      cache.evictOverflow() shouldBe 0
      registry.get("srcref.cache.evictions").counter().count() shouldBe 1.0
    }

    "githubRedirectUrl records resolutions, while githubRangeUrl, which /edit calls, does not" {
      val registry = SimpleMeterRegistry()
      SrcrefMetrics.install(registry)
      val invalidParams = mapOf("account" to "pambrose")

      githubRedirectUrl(emptyMap(), "http://localhost:8080") shouldBe ""
      registry.resolutions(ResolutionOutcome.SUCCESS) shouldBe 0.0
      registry.resolutions(ResolutionOutcome.ERROR) shouldBe 0.0

      githubRangeUrl(invalidParams, "http://localhost:8080").second shouldContain "Missing: repo value"
      registry.resolutions(ResolutionOutcome.ERROR) shouldBe 0.0

      githubRedirectUrl(invalidParams, "http://localhost:8080") shouldContain "/problem?"
      registry.resolutions(ResolutionOutcome.ERROR) shouldBe 1.0
      registry.get("srcref.resolution.duration").tag("outcome", "error").timer().count() shouldBe 1L
    }

    "calcLineNumber records regex timing on both match and error" {
      val registry = SimpleMeterRegistry()
      SrcrefMetrics.install(registry)

      calcLineNumber(["first", "second"], "second", 1, 0, true) shouldBe 2
      shouldThrow<IllegalArgumentException> {
        calcLineNumber(["first", "second"], "missing", 1, 0, true)
      }

      val timer = registry.get("srcref.regex.duration").timer()
      timer.count() shouldBe 2L
      timer.totalTime(TimeUnit.NANOSECONDS) shouldBeGreaterThanOrEqual 0.0
    }

    "fetchContent records cache_miss, cache_hit, rejected, and error fetch metrics" {
      val registry = SimpleMeterRegistry()
      SrcrefMetrics.install(registry)

      etag.set("\"metrics-etag\"")
      contentType.set("text/plain; charset=UTF-8")
      val okUrl = "http://localhost:$port/file?metrics-ok"
      contentCache.remove(okUrl)
      try {
        fetchContent(okUrl)
        fetchContent(okUrl)

        contentType.set("image/png")
        val rejectedUrl = "http://localhost:$port/file?metrics-rejected"
        contentCache.remove(rejectedUrl)
        shouldThrow<IllegalArgumentException> { fetchContent(rejectedUrl) }

        val unreachableUrl = "http://127.0.0.1:1/unreachable"
        shouldThrow<Exception> { fetchContent(unreachableUrl) }

        listOf(FetchOutcome.CACHE_MISS, FetchOutcome.CACHE_HIT, FetchOutcome.REJECTED, FetchOutcome.ERROR)
          .forEach { outcome ->
            registry.fetches(outcome) shouldBe 1.0
            registry.fetchTimerCount(outcome) shouldBe 1L
          }
      } finally {
        contentType.set("text/plain; charset=UTF-8")
        contentCache.remove(okUrl)
      }
    }

    "fetchContent fails on an HTTP error status instead of returning the error page as the file" {
      val registry = SimpleMeterRegistry()
      SrcrefMetrics.install(registry)

      val notFound = shouldThrow<IllegalArgumentException> { fetchContent("http://localhost:$port/missing") }
      notFound.message shouldContain "File not found"
      registry.fetches(FetchOutcome.NOT_FOUND) shouldBe 1.0
      registry.fetchTimerCount(FetchOutcome.NOT_FOUND) shouldBe 1L

      val forbidden = shouldThrow<IllegalStateException> { fetchContent("http://localhost:$port/forbidden") }
      forbidden.message shouldContain "HTTP 403"
      registry.fetches(FetchOutcome.ERROR) shouldBe 1.0

      registry.fetches(FetchOutcome.CACHE_MISS) shouldBe 0.0
    }

    "a fetch cancelled because the client left records no fetch metric" {
      val registry = SimpleMeterRegistry()
      SrcrefMetrics.install(registry)
      val arrived = CompletableDeferred<Unit>()
      slowRequestArrived.set(arrived)

      val fetch = launch { fetchContent("http://localhost:$port/slow") }
      arrived.await()
      fetch.cancelAndJoin()

      registry.get("srcref.github.fetches").counters().sumOf { it.count() } shouldBe 0.0
      registry.get("srcref.github.fetch.duration").timers().sumOf { it.count() } shouldBe 0L
    }

    "agentStatusText returns off for null agent" {
      agentStatusText(null) shouldBe "off"
    }

    "envOrDefault returns trimmed value when present and default when absent or blank" {
      envOrDefault("KEY", "fallback") { "  custom_path  " } shouldBe "custom_path"
      envOrDefault("KEY", "fallback") { null } shouldBe "fallback"
      envOrDefault("KEY", "fallback") { "" } shouldBe "fallback"
      envOrDefault("KEY", "fallback") { "   " } shouldBe "fallback"
    }
  }
}
