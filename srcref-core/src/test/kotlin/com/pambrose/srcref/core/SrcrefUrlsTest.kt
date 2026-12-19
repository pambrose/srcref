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

import com.pambrose.srcref.SrcrefUrls.encode
import com.pambrose.srcref.SrcrefUrls.srcrefToGithubUrl
import com.pambrose.srcref.SrcrefUrls.toQueryParams
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.apache.commons.text.StringEscapeUtils

class SrcrefUrlsTest :
  StringSpec(
    {
      "toQueryParams with simple pairs" {
        mapOf("key" to "value").toQueryParams(false) shouldBe "key=value"
      }

      "toQueryParams filters null values" {
        mapOf("key1" to "value1", "key2" to null).toQueryParams(false) shouldBe "key1=value1"
      }

      "toQueryParams with ignoreEndParams true filters optional params" {
        val params = mapOf("account" to "user", "eregex" to "pattern", "eoccur" to "1")
        val result = params.toQueryParams(true)
        result shouldContain "account=user"
        result shouldNotContain "eregex"
        result shouldNotContain "eoccur"
      }

      "toQueryParams with ignoreEndParams false includes optional params" {
        val params = mapOf("account" to "user", "eregex" to "pattern")
        val result = params.toQueryParams(false)
        result shouldContain "account=user"
        result shouldContain "eregex=pattern"
      }

      "toQueryParams with empty map returns empty string" {
        emptyMap<String, String?>().toQueryParams(false) shouldBe ""
      }

      "toQueryParams URL-encodes special characters" {
        val result = mapOf("key" to "hello world").toQueryParams(false)
        result shouldContain "key="
        result shouldNotContain "hello world"
      }

      "srcrefToGithubUrl produces correct URL structure" {
        val params = mapOf("account" to "user", "repo" to "myrepo")
        val url = srcrefToGithubUrl(params, prefix = "https://www.srcref.com")
        url shouldStartWith "https://www.srcref.com/github?"
        url shouldContain "account=user"
        url shouldContain "repo=myrepo"
      }

      "srcrefToGithubUrl with escapeHtml4" {
        val params = mapOf("account" to "user", "repo" to "myrepo")
        val url = srcrefToGithubUrl(params, escapeHtml4 = true, prefix = "https://www.srcref.com")
        url shouldContain "&amp;"
      }

      "srcrefToGithubUrl ignores end params when eregex is blank" {
        val params = mapOf("account" to "user", "eregex" to "")
        val url = srcrefToGithubUrl(params, prefix = "https://www.srcref.com")
        url shouldNotContain "eregex"
      }

      "srcrefToGithubUrl includes end params when eregex is present" {
        val params = mapOf("account" to "user", "eregex" to "pattern")
        val url = srcrefToGithubUrl(params, prefix = "https://www.srcref.com")
        url shouldContain "eregex=pattern"
      }

      "encode leaves only characters that need no escaping in a URL" {
        """a b&c=d/e?f#g+h%i"<>'é漢😀\(\)""".encode() shouldBe
          "a+b%26c%3Dd%2Fe%3Ff%23g%2Bh%25i%22%3C%3E%27%C3%A9%E6%BC%A2%F0%9F%98%80%5C%28%5C%29"
      }

      "srcrefToGithubUrl escapes HTML as Commons Text does" {
        val params =
          mapOf("account" to "a&b", "path" to "src/<é>/\"漢\".kt", "bregex" to "x < y && 'z'", "eregex" to "&amp;")
        listOf("https://www.srcref.com", "", "https://host/?a=1&b=\"<2>\"'&amp;").forEach { prefix ->
          srcrefToGithubUrl(params, escapeHtml4 = true, prefix = prefix) shouldBe
            StringEscapeUtils.escapeHtml4(srcrefToGithubUrl(params, prefix = prefix))
        }
      }
    },
  )
