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
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.TimeMark

class ContentCacheTest :
  StringSpec(
    {
      "CacheContent stores pageLines, etag, and contentLength" {
        val content = CacheContent(pageLines = ["line1", "line2"], etag = "abc123", contentLength = 100)
        content.pageLines shouldBe ["line1", "line2"]
        content.etag shouldBe "abc123"
        content.contentLength shouldBe 100
      }

      "CacheContent hits starts at 0" {
        val content = CacheContent(pageLines = ["line1"], etag = "abc", contentLength = 10)
        content.hits shouldBe 0
      }

      "CacheContent markReferenced increments hits" {
        val content = CacheContent(pageLines = ["line1"], etag = "abc", contentLength = 10)
        content.markReferenced()
        content.hits shouldBe 1
        content.markReferenced()
        content.hits shouldBe 2
      }

      "CacheContent age and lastReferenced are non-negative" {
        val content = CacheContent(pageLines = ["line1"], etag = "abc", contentLength = 10)
        content.age.isNegative() shouldBe false
        content.lastReferenced.isNegative() shouldBe false
      }

      "ContentCache set and get" {
        val cache = ContentCache()
        val content = CacheContent(pageLines = ["line1"], etag = "abc", contentLength = 10)
        cache["http://example.com"] = content
        cache["http://example.com"] shouldNotBe null
        cache["http://example.com"]!!.etag shouldBe "abc"
      }

      "ContentCache get returns null for missing key" {
        val cache = ContentCache()
        cache["http://nonexistent.com"] shouldBe null
      }

      "ContentCache size reflects entries" {
        val cache = ContentCache()
        cache.size shouldBe 0
        cache["url1"] = CacheContent(emptyList(), "e1", 10)
        cache.size shouldBe 1
        cache["url2"] = CacheContent(emptyList(), "e2", 20)
        cache.size shouldBe 2
      }

      "ContentCache remove works" {
        val cache = ContentCache()
        val content = CacheContent(["line"], "etag", 10)
        cache["url"] = content
        cache.remove("url") shouldNotBe null
        cache["url"] shouldBe null
      }

      "ContentCache remove nonexistent returns null" {
        val cache = ContentCache()
        cache.remove("nonexistent") shouldBe null
      }

      "ContentCache sortedByLastReferenced ordering" {
        val cache = ContentCache()
        val content1 = CacheContent(emptyList(), "e1", 10)
        cache["url1"] = content1
        Thread.sleep(15)
        val content2 = CacheContent(emptyList(), "e2", 20)
        cache["url2"] = content2
        // url2 was created later, so its lastReferenced elapsed time is smaller
        // sortedBy ascending: smallest elapsed (most recent) first
        val sorted = cache.sortedByLastReferenced()
        sorted.first().key shouldBe "url2"
        sorted.last().key shouldBe "url1"
      }

      "ContentCache overwrite replaces entry" {
        val cache = ContentCache()
        cache["url"] = CacheContent(["old"], "e1", 10)
        cache["url"] = CacheContent(["new"], "e2", 20)
        cache["url"]!!.pageLines shouldBe ["new"]
        cache["url"]!!.etag shouldBe "e2"
        cache.size shouldBe 1
      }

      "CacheContent markReferenced is visible across threads" {
        val content = CacheContent(pageLines = ["line1"], etag = "abc", contentLength = 10)
        Thread.sleep(50)
        // After sleeping, lastReferenced should be at least 50ms
        val elapsedBeforeUpdate = content.lastReferenced
        val t =
          thread {
            content.markReferenced()
          }
        t.join()
        content.hits shouldBe 1
        // After markReferenced, lastReferenced should be much smaller (more recent)
        (content.lastReferenced < elapsedBeforeUpdate) shouldBe true
      }

      "sorting by lastReferenced reads each entry once, so a key that moves mid-sort can't break the sort" {
        // lastReferenced is recomputed on every read, and markReferenced() can move it during a sort. This TimeMark
        // exaggerates that: each read returns a different value. A sort that reads the key per comparison then sees
        // inconsistent orderings, and TimSort throws "Comparison method violates its general contract". It notices only
        // about one such sort in eight, so the test sorts 100 times.
        val unstableMark =
          object : TimeMark {
            override fun elapsedNow(): Duration = Random.nextLong(1_000_000).nanoseconds
          }
        val cache = ContentCache(maxCacheSize = 10)
        repeat(50) {
          repeat(1_000) { i ->
            cache["url$i"] = CacheContent(emptyList(), "e$i", 1, referenced = unstableMark)
          }
          cache.sortedByLastReferenced().size shouldBe 1_000
          cache.evictOverflow() shouldBe 990
          cache.size shouldBe 10
        }
      }
    },
  )
