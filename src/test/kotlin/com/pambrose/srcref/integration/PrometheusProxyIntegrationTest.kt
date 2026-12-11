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

package com.pambrose.srcref.integration

import com.pambrose.srcref.AGENT_HEALTH_PATH
import com.pambrose.srcref.DEFAULT_AGENT_METRICS_PATH
import com.pambrose.srcref.DEFAULT_METRICS_PATH
import com.pambrose.srcref.Routes.configureRoutes
import com.pambrose.srcref.configureMetrics
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.prometheus.Proxy
import io.prometheus.agent.ktor.prometheusProxyAgent
import io.prometheus.proxy.ProxyOptions
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Duration.Companion.seconds

/**
 * End-to-end integration test running an in-process [Proxy] alongside srcref's embedded
 * [io.prometheus.agent.ktor.PrometheusProxyAgent]: verifies that `/srcref_metrics` and
 * `/srcref_agent_metrics` are scraped through the proxy, `/health/agent` reports the live
 * connection, and stopping the app unregisters both paths on the proxy.
 */
class PrometheusProxyIntegrationTest : StringSpec() {
  private val http = HttpClient.newHttpClient()
  private var scrapePort = 0
  private var agentPort = 0
  private lateinit var proxy: Proxy

  init {
    beforeSpec {
      scrapePort = freePort()
      agentPort = freePort()
      val args = listOf("--port", "$scrapePort", "--agent_port", "$agentPort")
      proxy = Proxy(options = ProxyOptions(args), proxyPort = scrapePort)
      proxy.startAsync().awaitRunning()
    }

    afterSpec {
      proxy.stopAsync().awaitTerminated()
    }

    "embedded agent serves srcref metrics and agent metrics through proxy until app stops" {
      val appMetricsPath = "/$DEFAULT_METRICS_PATH"
      val agentMetricsPath = "/$DEFAULT_AGENT_METRICS_PATH"

      testApplication {
        application {
          configureMetrics(proxyEndpoint = "localhost:$agentPort")
          configureRoutes()
        }
        startApplication()

        // Generate HTTP traffic and a resolution error so both Ktor and srcref counters are non-zero. Only the /github
        // redirect counts as a resolution; it redirects to /problem, since the repo and path are missing.
        client.get("/ping").status shouldBe HttpStatusCode.OK
        createClient { followRedirects = false }
          .get("/github?account=testuser")
          .status shouldBe HttpStatusCode.Found

        val appMetricsBody =
          eventually(30.seconds) {
            scrape(appMetricsPath).apply { statusCode() shouldBe 200 }.body()
          }
        appMetricsBody shouldContain "ktor_http_server_requests_seconds"
        appMetricsBody shouldContain "jvm_threads_live_threads"
        appMetricsBody shouldContain "srcref_resolutions_total{outcome=\"error\"} 1.0"
        appMetricsBody shouldContain "srcref_cache_entries"
        appMetricsBody shouldContain "srcref_cache_bytes"
        appMetricsBody shouldContain "srcref_github_fetches_total"

        val agentMetricsBody =
          eventually(30.seconds) {
            scrape(agentMetricsPath).apply { statusCode() shouldBe 200 }.body()
          }
        agentMetricsBody shouldContain "agent_"

        val agent = application.prometheusProxyAgent.shouldNotBeNull()
        agent.isConnected shouldBe true
        agent.proxyEndpoint shouldBe "localhost:$agentPort"

        client.get(AGENT_HEALTH_PATH).apply {
          status shouldBe HttpStatusCode.OK
          bodyAsText() shouldBe "connected to localhost:$agentPort"
        }
      }

      // After testApplication stops, the agent disconnects and the proxy drops both paths.
      eventually(30.seconds) { scrape(appMetricsPath).statusCode() shouldBe 404 }
      eventually(30.seconds) { scrape(agentMetricsPath).statusCode() shouldBe 404 }
    }

    "health/agent reports connecting when proxy is unreachable without failing the app" {
      val unusedPort = freePort()
      testApplication {
        application {
          configureMetrics(proxyEndpoint = "127.0.0.1:$unusedPort")
          configureRoutes()
        }
        startApplication()

        client.get("/ping").apply {
          status shouldBe HttpStatusCode.OK
          bodyAsText() shouldBe "pong"
        }
        client.get(AGENT_HEALTH_PATH).apply {
          status shouldBe HttpStatusCode.OK
          bodyAsText() shouldBe "connecting"
        }
      }
    }
  }

  private fun scrape(path: String): HttpResponse<String> =
    http.send(
      HttpRequest.newBuilder(URI.create("http://localhost:$scrapePort$path")).build(),
      HttpResponse.BodyHandlers.ofString(),
    )

  private companion object {
    fun freePort(): Int = ServerSocket(0).use { it.localPort }
  }
}
