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
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds

class SrcrefMetricsTest :
  StringSpec(
    {
      lateinit var server: EmbeddedServer<*, *>
      var port = 0
      val etag = AtomicReference("")
      val contentType = AtomicReference("text/plain; charset=UTF-8")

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
        scrape shouldContain "srcref_github_fetches_total{outcome=\"cache_hit\"} 0.0"
        scrape shouldContain "srcref_github_fetches_total{outcome=\"cache_miss\"} 0.0"
        scrape shouldContain "srcref_github_fetches_total{outcome=\"rejected\"} 0.0"
        scrape shouldContain "srcref_github_fetches_total{outcome=\"error\"} 0.0"
        scrape shouldContain "srcref_github_fetch_duration_seconds_count 0"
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
        metrics.recordFetch(FetchOutcome.CACHE_HIT, 10.milliseconds)
        metrics.recordFetch(FetchOutcome.CACHE_MISS, 25.milliseconds)
        metrics.recordFetch(FetchOutcome.REJECTED, 3.milliseconds)
        metrics.recordFetch(FetchOutcome.ERROR, 8.milliseconds)
        metrics.recordCacheEvictions(0)
        metrics.recordCacheEvictions(-1)
        metrics.recordCacheEvictions(3)

        registry.get("srcref.resolutions").tag("outcome", "success").counter().count() shouldBe 1.0
        registry.get("srcref.resolutions").tag("outcome", "error").counter().count() shouldBe 1.0
        registry.get("srcref.resolution.duration").tag("outcome", "success").timer().count() shouldBe 1L
        registry.get("srcref.resolution.duration").tag("outcome", "error").timer().count() shouldBe 1L
        registry.get("srcref.regex.duration").timer().count() shouldBe 1L
        registry.get("srcref.github.fetches").tag("outcome", "cache_hit").counter().count() shouldBe 1.0
        registry.get("srcref.github.fetches").tag("outcome", "cache_miss").counter().count() shouldBe 1.0
        registry.get("srcref.github.fetches").tag("outcome", "rejected").counter().count() shouldBe 1.0
        registry.get("srcref.github.fetches").tag("outcome", "error").counter().count() shouldBe 1.0
        registry.get("srcref.github.fetch.duration").timer().count() shouldBe 4L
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

      "githubRangeUrl skips metrics for empty params and records error metrics on invalid params" {
        val registry = SimpleMeterRegistry()
        SrcrefMetrics.install(registry)

        githubRangeUrl(emptyMap(), "http://localhost:8080")
        registry.get("srcref.resolutions").tag("outcome", "success").counter().count() shouldBe 0.0
        registry.get("srcref.resolutions").tag("outcome", "error").counter().count() shouldBe 0.0

        githubRangeUrl(mapOf("account" to "pambrose"), "http://localhost:8080")
        registry.get("srcref.resolutions").tag("outcome", "error").counter().count() shouldBe 1.0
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
        timer.totalTime(java.util.concurrent.TimeUnit.NANOSECONDS) shouldBeGreaterThanOrEqual 0.0
      }

      "fetchContent records cache_miss, cache_hit, and rejected fetch metrics" {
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

          registry.get("srcref.github.fetches").tag("outcome", "cache_miss").counter().count() shouldBe 1.0
          registry.get("srcref.github.fetches").tag("outcome", "cache_hit").counter().count() shouldBe 1.0
          registry.get("srcref.github.fetches").tag("outcome", "rejected").counter().count() shouldBe 1.0
          registry.get("srcref.github.fetches").tag("outcome", "error").counter().count() shouldBe 1.0
          registry.get("srcref.github.fetch.duration").timer().count() shouldBe 4L
        } finally {
          contentCache.remove(okUrl)
        }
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
    },
  )
