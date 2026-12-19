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

import com.pambrose.srcref.QueryParams.END_REGEX
import java.net.URLEncoder
import kotlin.text.Charsets.UTF_8

/**
 * Builds srcref URLs from query parameters, for [Api] and the server's pages.
 *
 * Uses nothing beyond the Kotlin and Java standard libraries, so the published library brings no other dependencies.
 *
 * @suppress
 */
@InternalSrcrefApi
object SrcrefUrls {
  // The server's Endpoints.GITHUB, which EndpointsTest checks against this
  private const val GITHUB_PATH = "github"

  /** URL-encodes this string as a query parameter's value. */
  fun String.encode(): String = URLEncoder.encode(this, UTF_8)

  /**
   * Converts this parameter map to a URL-encoded query string.
   *
   * @param ignoreEndParams if `true`, omits optional end-range parameters from the output.
   */
  fun Map<String, String?>.toQueryParams(ignoreEndParams: Boolean) =
    filter { !ignoreEndParams || it.key !in QueryParams.optionalParams }
      .map { (k, v) -> if (v != null) "$k=${v.encode()}" else "" }
      .filter { it.isNotBlank() }
      .joinToString("&")

  /**
   * Builds a srcref redirect URL from the given [params], optionally HTML-escaping the result.
   */
  fun srcrefToGithubUrl(
    params: Map<String, String?>,
    escapeHtml4: Boolean = false,
    prefix: String,
  ) = "$prefix/$GITHUB_PATH?${params.toQueryParams(params.missingEndRegex())}"
    .let { if (escapeHtml4) it.escapeHtml() else it }

  private fun Map<String, String?>.missingEndRegex() = this[END_REGEX.arg]?.isBlank() ?: true

  // The ampersand goes first, so it doesn't escape the entities the others add
  private fun String.escapeHtml() =
    replace("&", "&amp;")
      .replace("<", "&lt;")
      .replace(">", "&gt;")
      .replace("\"", "&quot;")
}
