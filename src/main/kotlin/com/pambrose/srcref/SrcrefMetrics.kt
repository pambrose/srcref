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

package com.pambrose.srcref

import io.micrometer.core.instrument.Counter
import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.Duration as JavaDuration
import kotlin.time.Duration
import kotlin.time.toJavaDuration

/**
 * Application-specific Micrometer metrics for srcref, exported alongside Ktor HTTP and JVM metrics.
 *
 * Registered meters (exported with Prometheus naming conventions):
 * - `srcref_resolutions_total{outcome}` — `/github` permalink redirects (`success`, `error`); `/edit` previews are not
 *   counted
 * - `srcref_resolution_duration_seconds{outcome}` — end-to-end `/github` permalink resolution duration
 * - `srcref_regex_duration_seconds` — individual regex line-matching duration
 * - `srcref_github_fetches_total{outcome}` — GitHub raw file fetches (`cache_hit`, `cache_miss`, `not_found`,
 *   `rejected`, `error`)
 * - `srcref_github_fetch_duration_seconds{outcome}` — upstream GitHub raw file HTTP fetch duration
 * - `srcref_cache_entries` — current number of entries in [ContentCache]
 * - `srcref_cache_bytes` — total cached content bytes in [ContentCache]
 * - `srcref_cache_evictions_total` — total entries evicted by LRU cache cleanup
 *
 * A fetch or resolution cancelled because the client disconnected is not recorded.
 */
internal class SrcrefMetrics(
  registry: MeterRegistry,
  cache: ContentCache = ContentCache.contentCache,
) {
  internal enum class ResolutionOutcome(
    val label: String,
  ) {
    SUCCESS("success"),
    ERROR("error"),
  }

  internal enum class FetchOutcome(
    val label: String,
  ) {
    CACHE_HIT("cache_hit"),
    CACHE_MISS("cache_miss"),

    // GitHub returned 404: usually a mistyped account, repo, branch, or path, so kept apart from ERROR
    NOT_FOUND("not_found"),

    // Binary content, or larger than MAX_LENGTH
    REJECTED("rejected"),

    // Any other HTTP error status, or a network failure
    ERROR("error"),
  }

  private val resolutions =
    ResolutionOutcome.entries.associateWith { outcome ->
      Counter
        .builder("srcref.resolutions")
        .description("Total GitHub permalink resolution attempts by outcome")
        .tag("outcome", outcome.label)
        .register(registry)
    }

  private val resolutionDurations =
    ResolutionOutcome.entries.associateWith { outcome ->
      Timer
        .builder("srcref.resolution.duration")
        .description("End-to-end GitHub permalink resolution duration")
        .tag("outcome", outcome.label)
        .publishPercentileHistogram()
        .minimumExpectedValue(JavaDuration.ofMillis(1))
        .maximumExpectedValue(JavaDuration.ofSeconds(10))
        .register(registry)
    }

  private val regexDuration =
    Timer
      .builder("srcref.regex.duration")
      .description("Duration of regex line-number searches")
      .publishPercentileHistogram()
      .minimumExpectedValue(JavaDuration.ofNanos(100_000))
      .maximumExpectedValue(JavaDuration.ofSeconds(5))
      .register(registry)

  private val githubFetches =
    FetchOutcome.entries.associateWith { outcome ->
      Counter
        .builder("srcref.github.fetches")
        .description("Total GitHub raw file fetches by outcome")
        .tag("outcome", outcome.label)
        .register(registry)
    }

  // Tagged by outcome so fast 304 revalidations don't hide the duration of full downloads (cache_miss)
  private val githubFetchDurations =
    FetchOutcome.entries.associateWith { outcome ->
      Timer
        .builder("srcref.github.fetch.duration")
        .description("Duration of upstream GitHub raw file HTTP fetches by outcome")
        .tag("outcome", outcome.label)
        .publishPercentileHistogram()
        .minimumExpectedValue(JavaDuration.ofMillis(10))
        .maximumExpectedValue(JavaDuration.ofSeconds(30))
        .register(registry)
    }

  private val cacheEvictions =
    Counter
      .builder("srcref.cache.evictions")
      .description("Total entries evicted from the content cache by LRU cleanup")
      .register(registry)

  init {
    val _ =
      Gauge
        .builder("srcref.cache.entries") { cache.size.toDouble() }
        .description("Current number of entries in the content cache")
        .register(registry)

    val _ =
      Gauge
        .builder("srcref.cache.bytes") { cache.totalContentBytes.toDouble() }
        .description("Total cached content length in bytes")
        .baseUnit("bytes")
        .register(registry)
  }

  fun recordResolution(
    outcome: ResolutionOutcome,
    duration: Duration,
  ) {
    resolutions.getValue(outcome).increment()
    resolutionDurations.getValue(outcome).record(duration.toJavaDuration())
  }

  fun recordRegexMatch(duration: Duration) {
    regexDuration.record(duration.toJavaDuration())
  }

  fun recordFetch(
    outcome: FetchOutcome,
    duration: Duration,
  ) {
    githubFetches.getValue(outcome).increment()
    githubFetchDurations.getValue(outcome).record(duration.toJavaDuration())
  }

  fun recordCacheEvictions(count: Int) {
    if (count > 0) cacheEvictions.increment(count.toDouble())
  }

  companion object {
    @Volatile
    internal var current: SrcrefMetrics = SrcrefMetrics(SimpleMeterRegistry())
      private set

    internal fun install(
      registry: MeterRegistry,
      cache: ContentCache = ContentCache.contentCache,
    ): SrcrefMetrics = SrcrefMetrics(registry, cache).also { current = it }
  }
}
