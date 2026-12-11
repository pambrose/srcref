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

import io.ktor.http.ContentType.Text.Plain
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.metrics.micrometer.MicrometerMetrics
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.util.AttributeKey
import io.micrometer.prometheusmetrics.PrometheusConfig
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import io.prometheus.agent.EmbeddedAgentInfo
import io.prometheus.agent.ktor.PrometheusProxyAgent
import io.prometheus.agent.ktor.prometheusProxyAgent
import kotlin.time.Duration.Companion.seconds

internal const val AGENT_HEALTH_PATH = "/health/agent"
internal const val DEFAULT_METRICS_PATH = "srcref_metrics"
internal const val DEFAULT_AGENT_METRICS_PATH = "srcref_agent_metrics"

// Keeps agent shutdown inside typical container SIGTERM grace windows (e.g., Railway / Cloud Run's 10s).
private val AGENT_STOP_TIMEOUT = 8.seconds

internal val MeterRegistryKey = AttributeKey<PrometheusMeterRegistry>("Srcref.meterRegistry")

internal val Application.meterRegistry: PrometheusMeterRegistry?
  get() = attributes.getOrNull(MeterRegistryKey)

/**
 * Installs [MicrometerMetrics], registers [SrcrefMetrics], and embeds the [PrometheusProxyAgent] Ktor plugin.
 *
 * The embedded agent reads [meterRegistry] in-process at [appMetricsPath] (default `srcref_metrics`) and serves
 * its own metrics at [agentMetricsPath] (default `srcref_agent_metrics`), so srcref opens no `/metrics` route or
 * scraping port. Connection settings come from the environment via `fromEnvironment()` (`PROMETHEUS_PROXY`,
 * `PROMETHEUS_AGENT_TOKEN`, `PROMETHEUS_PROXY_CERT`, `PROMETHEUS_PROXY_AUTHORITY`). Without `PROMETHEUS_PROXY`
 * (or `PROXY_HOSTNAME`), the agent stays off and the application runs normally.
 */
internal fun Application.configureMetrics(
  meterRegistry: PrometheusMeterRegistry = PrometheusMeterRegistry(PrometheusConfig.DEFAULT),
  appMetricsPath: String = envOrDefault("PROMETHEUS_METRICS_PATH", DEFAULT_METRICS_PATH),
  agentMetricsPath: String = envOrDefault("PROMETHEUS_AGENT_METRICS_PATH", DEFAULT_AGENT_METRICS_PATH),
  proxyEndpoint: String? = null,
) {
  attributes.put(MeterRegistryKey, meterRegistry)

  // MicrometerMetrics goes first so it configures the registry before application meters are registered.
  install(MicrometerMetrics) {
    // Ktor's default config instantiates a LoggingMeterRegistry; close it so its background scheduler doesn't leak.
    if (registry !== meterRegistry) registry.close()
    registry = meterRegistry
  }

  val _ = SrcrefMetrics.install(meterRegistry)

  install(PrometheusProxyAgent) {
    registry = meterRegistry.prometheusRegistry
    path = appMetricsPath

    agent {
      name = "srcref-${BuildConfig.VERSION}"
      fromEnvironment()
      if (proxyEndpoint != null) proxy = proxyEndpoint
      agentMetricsAt(path = agentMetricsPath)
      stopTimeout = AGENT_STOP_TIMEOUT
    }
  }
}

/**
 * Exposes the embedded Prometheus Proxy agent's live connection status at `/health/agent`.
 *
 * Always responds with HTTP 200 so a disconnected or unconfigured proxy never takes srcref out of a load balancer.
 */
internal fun Route.agentHealth() {
  get(AGENT_HEALTH_PATH) {
    call.respondText(agentStatusText(call.application.prometheusProxyAgent), Plain)
  }
}

internal fun agentStatusText(agent: EmbeddedAgentInfo?): String =
  when {
    agent == null -> "off"
    agent.isConnected -> "connected to ${agent.proxyEndpoint}"
    else -> "connecting"
  }

internal fun envOrDefault(
  name: String,
  default: String,
  env: (String) -> String? = System::getenv,
): String = env(name)?.trim()?.takeIf { it.isNotEmpty() } ?: default
