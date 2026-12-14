/*
 * Copyright © 2026 Paul Ambrose (pambrose@mac.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package com.readingbat.server

import com.readingbat.BuildConfig
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.config.ApplicationConfig
import io.prometheus.agent.ktor.PrometheusProxyAgent
import io.prometheus.metrics.model.registry.PrometheusRegistry
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The Prometheus agent, embedded with prometheus-proxy's Ktor plugin.
 *
 * The agent connects out to a Prometheus proxy and serves the server's metrics registry,
 * `PrometheusRegistry.defaultRegistry`, in-process at a proxy path, so Prometheus scrapes the proxy
 * and the server opens no metrics port. The plugin starts the agent once the server has started, and
 * stops it as the server stops.
 *
 * Its settings are the `prometheus-proxy.agent` section of the server's config file, then the
 * environment: `PROMETHEUS_PROXY`, `PROMETHEUS_AGENT_TOKEN`, and `PROMETHEUS_PROXY_CERT` (with
 * `PROMETHEUS_PROXY_AUTHORITY`) replace the section's proxy, token, and trust certificate. Without a
 * proxy, as on a developer's machine or in the tests, the agent stays off and the server runs on.
 */
internal object PrometheusAgent {
  /** The proxy path the server's registry is served at, unless `prometheus-proxy.agent.path` names another. */
  internal const val DEFAULT_METRICS_PATH = "readingbat_metrics"

  /** The agent's name on the proxy's dashboard and in its logs, unless `prometheus-proxy.agent.name` gives one. */
  internal val defaultAgentName = "readingbat-${BuildConfig.CORE_VERSION}"

  /**
   * How long the server's shutdown waits for the agent's stop, unless `prometheus-proxy.agent.stop-timeout`
   * gives a time. The plugin's own default is 30 seconds, but Cloud Run kills a container 10 seconds
   * after SIGTERM, and the plugin stops the agent before the server drains its requests, so the agent's
   * stop must leave the drain room inside that window. The stop takes far less unless it hangs: this
   * only bounds the wait.
   */
  internal val DEFAULT_STOP_TIMEOUT = 5.seconds

  private const val STOP_TIMEOUT_KEY = "prometheus-proxy.agent.stop-timeout"

  /**
   * The stop timeout to give the agent: [DEFAULT_STOP_TIMEOUT], or null when the file's
   * `prometheus-proxy.agent.stop-timeout` gives one, which the plugin applies itself. A blank value
   * counts as unset, as the plugin reads it.
   *
   * The file is read here, not from the builder, because the plugin presets its 30-second default before
   * it applies the file, so the `agent { }` block cannot tell a file value from that preset.
   */
  internal fun stopTimeoutUnlessConfigured(config: ApplicationConfig): Duration? =
    if (config.propertyOrNull(STOP_TIMEOUT_KEY)?.getString().isNullOrBlank()) DEFAULT_STOP_TIMEOUT else null

  /**
   * Fails with an [IllegalArgumentException] when the old agent settings would still have started an
   * agent: [legacyAgentEnabled] is `agent.enabled`, or `AGENT_ENABLED`, which overrides it.
   *
   * readingbat-core used to start the agent itself, from the config file's `agent` section, when
   * `agent.enabled` was true. The plugin reads none of that section, so a deployment that still
   * relied on it would start without its agent and lose its metrics without a word. Old settings are
   * not translated, as pgjdbc-ng's are not ([DbmsSettings]): startup fails instead, with a message
   * naming the replacement.
   */
  internal fun requireNoLegacyAgentSettings(legacyAgentEnabled: Boolean) {
    require(!legacyAgentEnabled) {
      "AGENT_ENABLED (agent.enabled) is true, but readingbat-core no longer starts the Prometheus agent from " +
        "the agent section. It embeds the agent with prometheus-proxy's Ktor plugin, which reads the " +
        "prometheus-proxy.agent section and PROMETHEUS_PROXY, and starts it whenever a proxy is set. Move " +
        "agent.proxy.hostname to prometheus-proxy.agent.proxy (or PROMETHEUS_PROXY), agent.consolidated to " +
        "prometheus-proxy.agent.consolidated, and each agent.pathConfigs entry to prometheus-proxy.agent.paths, " +
        "then remove AGENT_ENABLED and agent.enabled"
    }
  }

  /**
   * Installs the agent, serving the server's registry at `prometheus-proxy.agent.path`, or
   * [DEFAULT_METRICS_PATH] without one, with a stop that waits at most [DEFAULT_STOP_TIMEOUT] unless
   * `prometheus-proxy.agent.stop-timeout` gives a time. `Application.prometheusProxyAgent` gives its
   * handle while it runs, and null while it is off.
   */
  internal fun Application.installPrometheusAgent() {
    val stopTimeoutDefault = stopTimeoutUnlessConfigured(environment.config)
    install(PrometheusProxyAgent) {
      registry = PrometheusRegistry.defaultRegistry
      if (path.isNullOrBlank())
        path = DEFAULT_METRICS_PATH
      agent {
        if (name.isNullOrBlank())
          name = defaultAgentName
        stopTimeoutDefault?.also { stopTimeout = it }
        // After the file's settings, so a variable that is set replaces the file's value
        fromEnvironment()
      }
    }
  }
}
