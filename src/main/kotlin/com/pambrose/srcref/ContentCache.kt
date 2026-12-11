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

import com.pambrose.common.util.isNotNull
import com.pambrose.common.util.simpleClassName
import com.pambrose.srcref.SrcrefMetrics.FetchOutcome
import com.pambrose.srcref.Urls.RAW_PREFIX
import com.pambrose.srcref.Urls.toInt
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.request.get
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.plusAssign
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource.Monotonic
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

/**
 * In-memory LRU cache for GitHub raw file content, keyed by raw URL.
 *
 * Supports ETag-based conditional requests (HTTP 304) to avoid re-downloading unchanged files.
 * A background daemon thread evicts the least-recently-referenced entries every 5 minutes
 * when the cache exceeds [MAX_CACHE_SIZE][System.getenv].
 */
internal class ContentCache(
  internal val maxCacheSize: Int = System.getenv("MAX_CACHE_SIZE")?.toInt() ?: 2048,
) {
  private val contentMap: ConcurrentHashMap<String, CacheContent> = ConcurrentHashMap()
  private val maxLength = System.getenv("MAX_LENGTH")?.toInt() ?: (5 * 1048576)

  /**
   * A cached file entry containing the file's lines, its ETag, and access statistics.
   *
   * @property pageLines the lines of the cached file content.
   * @property etag the HTTP ETag for conditional re-fetching.
   * @property contentLength the Content-Length of the original response.
   */
  class CacheContent(
    internal val pageLines: List<String>,
    internal val etag: String,
    internal val contentLength: Int,
    private val references: AtomicInt = AtomicInt(0),
    @Volatile private var referenced: TimeMark = Monotonic.markNow(),
    private val created: TimeMark = Monotonic.markNow(),
  ) {
    val age: Duration get() = created.elapsedNow()
    val lastReferenced: Duration get() = referenced.elapsedNow()
    val hits get() = references.load()

    fun markReferenced() {
      referenced = Monotonic.markNow()
      references += 1
    }
  }

  val size get() = contentMap.size

  internal val totalContentBytes: Long get() = contentMap.values.sumOf { it.contentLength.toLong() }

  // Reads each entry's lastReferenced once, for sorting. It is recomputed on every read and moves when a request calls
  // markReferenced(), so a sort that read it per comparison could see inconsistent orderings and make TimSort throw
  // "Comparison method violates its general contract".
  private fun entriesWithLastReferenced(): List<Pair<Map.Entry<String, CacheContent>, Duration>> =
    contentMap.entries.map { it to it.value.lastReferenced }

  fun sortedByLastReferenced(): List<Map.Entry<String, CacheContent>> =
    entriesWithLastReferenced().sortedBy { it.second }.map { it.first }

  fun remove(url: String) = contentMap.remove(url)

  internal fun evictOverflow(): Int {
    val overflow = size - maxCacheSize
    if (overflow <= 0) return 0
    logger.info { "Cache size: $size exceeds max: $maxCacheSize" }
    var evicted = 0
    entriesWithLastReferenced().sortedByDescending { it.second }.take(overflow)
      .forEach { (entry, _) ->
        val k = entry.key
        logger.info { "Removing $k from cache" }
        if (remove(k) != null) evicted++
      }
    if (evicted > 0) SrcrefMetrics.current.recordCacheEvictions(evicted)
    return evicted
  }

  operator fun set(
    url: String,
    value: CacheContent,
  ) {
    contentMap[url] = value
  }

  operator fun get(url: String): CacheContent? = contentMap[url]

  companion object {
    private val logger = KotlinLogging.logger {}
    internal val contentCache = ContentCache()

    init {
      logger.info { "Starting cache cleanup thread" }

      val _ =
        thread(
          name = "Cache Cleanup",
          isDaemon = true,
        ) {
          while (true) {
            runCatching {
              val _ = contentCache.evictOverflow()
            }.onFailure { e ->
              logger.error(e) { "Exception in Cache Cleanup ${e.simpleClassName} ${e.message}" }
            }
            Thread.sleep(5.minutes.inWholeMilliseconds)
          }
        }
    }

    private fun String.isInvalidContentType() =
      startsWith("application/") ||
        startsWith("image/") ||
        startsWith("video/") ||
        startsWith("model/") ||
        startsWith("font/") ||
        startsWith("audio/")

    private val httpClient =
      HttpClient(CIO) {
        install(HttpRequestRetry) {
          retryOnServerErrors(maxRetries = 3)
          exponentialDelay()
        }
      }

    /**
     * Fetches the file content at [url], using cached content with ETag validation when available.
     *
     * Returns the file as a list of lines. Throws [IllegalArgumentException] if the file is not found, the content
     * type is binary, or the content length exceeds the configured maximum, and [IllegalStateException] for any other
     * HTTP error status.
     */
    internal suspend fun fetchContent(url: String): List<String> {
      val cacheItem = contentCache[url]
      val start = Monotonic.markNow()
      var outcome = FetchOutcome.ERROR
      try {
        val response =
          httpClient.get(url) {
            if (cacheItem.isNotNull() && cacheItem.etag.isNotBlank()) {
              logger.info { "Setting ETag: ${cacheItem.etag} for url: ${url.removePrefix(RAW_PREFIX)}" }
              headers.append(HttpHeaders.IfNoneMatch, cacheItem.etag)
            }
          }

        // Without this, an error page (e.g., GitHub's "404: Not Found") would be searched as if it were the file
        val status = response.status
        if (!status.isSuccess() && status != HttpStatusCode.NotModified) {
          val path = url.removePrefix(RAW_PREFIX)
          outcome = if (status == HttpStatusCode.NotFound) FetchOutcome.NOT_FOUND else FetchOutcome.ERROR
          require(status != HttpStatusCode.NotFound) { "File not found: $path" }
          error("Fetching $path failed: HTTP $status")
        }

        response.headers[HttpHeaders.ContentType]?.also { contentType ->
          if (contentType.isInvalidContentType()) {
            val msg = "Invalid content type: $contentType"
            logger.warn { msg }
            outcome = FetchOutcome.REJECTED
            throw IllegalArgumentException(msg)
          } else if (!contentType.startsWith("text/")) {
            logger.warn { "Unanticipated content type: $contentType" }
          }
        }

        return when {
          response.status == HttpStatusCode.NotModified && cacheItem.isNotNull() -> {
            outcome = FetchOutcome.CACHE_HIT
            cacheItem.run {
              logger.info { "Returning cached content for ETag: $etag and url: ${url.removePrefix(RAW_PREFIX)}" }
              markReferenced()
              pageLines
            }
          }

          else -> {
            val contentLength = HttpHeaders.ContentLength
            val length = response.headers[contentLength].toInt { "$contentLength header is null or not an integer" }
            if (length >= contentCache.maxLength) {
              val msg = "$contentLength exceeds maximum length: $length"
              logger.warn { msg }
              outcome = FetchOutcome.REJECTED
              throw IllegalArgumentException(msg)
            }

            val etag = response.headers[HttpHeaders.ETag] ?: ""
            val pageLines = response.body<String>().lines()
            if (etag.isNotBlank()) {
              logger.info { "Adding item to content cache -- ETag: $etag and url: ${url.removePrefix(RAW_PREFIX)}" }
              val now = Monotonic.markNow()
              contentCache[url] =
                CacheContent(
                  pageLines = pageLines,
                  etag = etag,
                  contentLength = length,
                  referenced = now,
                  created = now,
                ).apply { markReferenced() }
            }
            outcome = FetchOutcome.CACHE_MISS
            pageLines
          }
        }
      } finally {
        // A fetch cancelled because the client disconnected has no outcome to record
        if (currentCoroutineContext().isActive) SrcrefMetrics.current.recordFetch(outcome, start.elapsedNow())
      }
    }
  }
}
