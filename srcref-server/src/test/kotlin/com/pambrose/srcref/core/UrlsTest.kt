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

import com.pambrose.srcref.QueryParams
import com.pambrose.srcref.Urls.githubRangeUrl
import com.pambrose.srcref.Urls.toInt
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith

class UrlsTest :
  StringSpec(
    {
      "toInt with valid int" {
        "42".toInt { "error" } shouldBe 42
      }

      "toInt with negative int" {
        "-5".toInt { "error" } shouldBe -5
      }

      "toInt with null throws" {
        shouldThrow<IllegalArgumentException> {
          (null as String?).toInt { "custom error" }
        }.message shouldBe "custom error"
      }

      "toInt with non-numeric throws" {
        shouldThrow<IllegalArgumentException> {
          "abc".toInt { "custom error" }
        }.message shouldBe "custom error"
      }

      "toInt with empty string throws" {
        shouldThrow<IllegalArgumentException> {
          "".toInt { "custom error" }
        }.message shouldBe "custom error"
      }

      "toInt with decimal throws" {
        shouldThrow<IllegalArgumentException> {
          "1.5".toInt { "custom error" }
        }.message shouldBe "custom error"
      }

      "githubRangeUrl with empty params returns empty pair" {
        val (url, msg) = githubRangeUrl(emptyMap(), "http://localhost:8080")
        url shouldBe ""
        msg shouldBe ""
      }

      "githubRangeUrl with all-blank params returns empty pair" {
        val params = QueryParams.entries.associate { it.arg to "" }
        val (url, msg) = githubRangeUrl(params, "http://localhost:8080")
        url shouldBe ""
        msg shouldBe ""
      }

      "githubRangeUrl with missing required param returns problem URL" {
        val params = mapOf("account" to "test", "repo" to null, "branch" to null, "path" to null)
        val (url, msg) = githubRangeUrl(params, "http://localhost:8080")
        url shouldContain "problem"
        msg shouldContain "Missing: repo value"
      }

      "githubRangeUrl with missing path returns problem URL" {
        val params =
          mapOf(
            "account" to "u",
            "repo" to "r",
            "branch" to "main",
            "path" to "",
            "bregex" to "x",
          )
        val (url, msg) = githubRangeUrl(params, "http://localhost:8080")
        url shouldContain "problem"
        msg shouldContain "Missing: path value"
      }

      "githubRangeUrl with blank branch returns problem URL" {
        val params =
          mapOf(
            "account" to "u",
            "repo" to "r",
            "branch" to "",
            "path" to "f.kt",
            "bregex" to "x",
          )
        val (url, msg) = githubRangeUrl(params, "http://localhost:8080")
        url shouldContain "problem"
        msg shouldContain "Missing: branch value"
      }

      "githubRangeUrl propagates the request prefix into the problem URL" {
        val params = mapOf("account" to "u", "repo" to "")
        val (url, _) = githubRangeUrl(params, "https://example.test")
        url shouldStartWith "https://example.test/problem?"
      }

      "githubRangeUrl includes the original params in the problem query string" {
        val params = mapOf("account" to "alice", "repo" to "")
        val (url, _) = githubRangeUrl(params, "http://localhost:8080")
        url shouldContain "account=alice"
      }
    },
  )
