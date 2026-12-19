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

import com.pambrose.srcref.Api.srcrefUrl
import com.pambrose.srcref.Endpoints
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith

class EndpointsTest :
  StringSpec(
    {
      "Endpoints has 8 entries" {
        Endpoints.entries.size shouldBe 8
      }

      "path returns lowercase name for all entries" {
        Endpoints.entries.forEach { endpoint ->
          endpoint.path shouldBe endpoint.name.lowercase()
        }
      }

      "toString returns path for all entries" {
        Endpoints.entries.forEach { endpoint ->
          endpoint.toString() shouldBe endpoint.path
        }
      }

      "the library builds its URLs for the GITHUB endpoint" {
        srcrefUrl(account = "a", repo = "r", path = "p", beginRegex = "b", prefix = "http://host") shouldStartWith
          "http://host/${Endpoints.GITHUB.path}?"
      }
    },
  )
