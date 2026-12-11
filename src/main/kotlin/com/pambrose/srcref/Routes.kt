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

import com.codahale.metrics.jvm.ThreadDump
import com.pambrose.common.response.redirectTo
import com.pambrose.srcref.Endpoints.CACHE
import com.pambrose.srcref.Endpoints.EDIT
import com.pambrose.srcref.Endpoints.GITHUB
import com.pambrose.srcref.Endpoints.PING
import com.pambrose.srcref.Endpoints.PROBLEM
import com.pambrose.srcref.Endpoints.THREADDUMP
import com.pambrose.srcref.Endpoints.VERSION
import com.pambrose.srcref.Endpoints.WHAT
import com.pambrose.srcref.Urls.MSG
import com.pambrose.srcref.Urls.githubRangeUrl
import com.pambrose.srcref.pages.Cache.displayCache
import com.pambrose.srcref.pages.Common.URL_PREFIX
import com.pambrose.srcref.pages.Edit.displayEdit
import com.pambrose.srcref.pages.Error.displayException
import com.pambrose.srcref.pages.Version.displayVersion
import com.pambrose.srcref.pages.What.displayWhat
import io.github.oshai.kotlinlogging.KotlinLogging
import io.ktor.http.ContentType.Text.Plain
import io.ktor.server.application.Application
import io.ktor.server.http.content.staticResources
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.io.ByteArrayOutputStream
import java.lang.management.ManagementFactory

/**
 * HTTP route definitions for the srcref web service.
 *
 * Maps each [Endpoints] path to its handler, including the main edit form, GitHub redirect,
 * error display, health check, and administrative endpoints.
 */
object Routes {
  private val logger = KotlinLogging.logger {}

  /** Installs all srcref routes into the Ktor application's routing tree. */
  fun Application.configureRoutes() {
    routing {
      // This will redirect to the www subdomain
      get("/") { redirectTo { "$URL_PREFIX/${EDIT.path}" } }

      get(EDIT.path) {
        val params = readQueryParams()
        logger.info { params }
        displayEdit(params)
      }

      get(GITHUB.path) {
        val params = readQueryParams()
        logger.info { params }
        if (call.request.queryParameters.contains(EDIT.path)) {
          displayEdit(params)
        } else {
          redirectTo { githubRangeUrl(params, URL_PREFIX).first }
        }
      }

      get(PROBLEM.path) {
        val params = readQueryParams()
        val msg = readMsg()
        displayException(params, msg)
      }

      get(WHAT.path) { displayWhat() }

      get(CACHE.path) { displayCache() }

      get(VERSION.path) { displayVersion() }

      get(PING.path) { call.respondText("pong", Plain) }

      agentHealth()

      get(THREADDUMP.path) {
        try {
          ByteArrayOutputStream()
            .apply {
              use { ThreadDumpInfo.threadDump.dump(true, true, it) }
            }.let { baos ->
              String(baos.toByteArray(), Charsets.UTF_8)
            }
        } catch (e: NoClassDefFoundError) {
          "Sorry, your runtime environment does not allow dump threads."
        }.also {
          call.respondText(it, Plain)
        }
      }

      get("robots.txt") {
        call.respondText(
          """
            User-agent: *
            Disallow: /${PROBLEM.path}
            Disallow: /${CACHE.path}
            Disallow: /${THREADDUMP.path}
            Disallow: $AGENT_HEALTH_PATH
          """.trimIndent(),
          Plain,
        )
      }

      staticResources("/", "public")
    }
  }

  private fun RoutingContext.readMsg() = call.request.queryParameters[MSG] ?: "Missing message value"

  private fun RoutingContext.readQueryParams() =
    buildMap {
      QueryParams.entries
        .map { it.arg }
        .forEach { arg -> put(arg, call.request.queryParameters[arg]) }
    }

  private object ThreadDumpInfo {
    val threadDump by lazy { ThreadDump(ManagementFactory.getThreadMXBean()) }
  }
}
