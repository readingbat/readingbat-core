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

import com.readingbat.server.PrometheusAgent.DEFAULT_METRICS_PATH
import com.readingbat.server.PrometheusAgent.DEFAULT_STOP_TIMEOUT
import com.readingbat.server.PrometheusAgent.defaultAgentName
import com.readingbat.server.PrometheusAgent.installPrometheusAgent
import com.readingbat.server.PrometheusAgent.requireNoLegacyAgentSettings
import com.readingbat.server.PrometheusAgent.stopTimeoutUnlessConfigured
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import io.prometheus.Proxy
import io.prometheus.agent.ktor.prometheusProxyAgent
import io.prometheus.metrics.core.metrics.Counter
import io.prometheus.metrics.model.registry.PrometheusRegistry
import io.prometheus.proxy.ProxyOptions
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Duration.Companion.seconds

/**
 * Tests for [PrometheusAgent]: the guard that stops startup on the old agent settings, and the
 * agent the server embeds with prometheus-proxy's Ktor plugin, scraped through a proxy running in
 * this JVM as Prometheus would scrape it.
 */
class PrometheusAgentTest : StringSpec() {
  private val http = HttpClient.newHttpClient()
  private lateinit var proxy: Proxy

  init {
    beforeSpec {
      val args = listOf("--port", "$SCRAPE_PORT", "--agent_port", "$AGENT_PORT")
      proxy = Proxy(options = ProxyOptions(args), proxyPort = SCRAPE_PORT)
      proxy.startAsync().awaitRunning()
    }

    afterSpec {
      proxy.stopAsync().awaitTerminated()
    }

    "the old agent settings stop startup while they would start an agent" {
      val e = shouldThrow<IllegalArgumentException> { requireNoLegacyAgentSettings(legacyAgentEnabled = true) }
      e.message shouldContain "AGENT_ENABLED"
      e.message shouldContain "prometheus-proxy.agent.proxy"
      e.message shouldContain "PROMETHEUS_PROXY"
    }

    "the old agent settings are let through once they are off" {
      shouldNotThrowAny { requireNoLegacyAgentSettings(legacyAgentEnabled = false) }
    }

    "the agent's stop waits 5 seconds unless the config file gives a stop timeout" {
      DEFAULT_STOP_TIMEOUT shouldBe 5.seconds
      stopTimeoutUnlessConfigured(MapApplicationConfig()) shouldBe DEFAULT_STOP_TIMEOUT
      // Blank, as an unset ${?VAR} substitution leaves it, the plugin reads it as unset
      stopTimeoutUnlessConfigured(MapApplicationConfig(STOP_TIMEOUT_KEY to " ")) shouldBe DEFAULT_STOP_TIMEOUT
      // The file's value is the plugin's to apply, so none is given over it
      stopTimeoutUnlessConfigured(MapApplicationConfig(STOP_TIMEOUT_KEY to "8s")).shouldBeNull()
    }

    "without a proxy the agent stays off and the server runs on" {
      testApplication {
        environment { config = MapApplicationConfig() }
        application { installPrometheusAgent() }
        startApplication()

        application.prometheusProxyAgent.shouldBeNull()
      }
    }

    "the proxy serves the server's registry at the default path until the server stops" {
      withTestCounter {
        testApplication {
          environment { config = MapApplicationConfig("prometheus-proxy.agent.proxy" to "localhost:$AGENT_PORT") }
          application { installPrometheusAgent() }
          startApplication()

          // The proxy answers 404 for the path until the agent has registered it
          val body = eventually(30.seconds) { scrape(DEFAULT_METRICS_PATH).apply { statusCode() shouldBe 200 }.body() }
          body shouldContain "${COUNTER_NAME}_total 3.0"
          // The agent's own metrics are left out of the registry's path, served at metrics-proxy-path if anywhere
          body shouldNotContain "agent_start_time_seconds"

          val agent = application.prometheusProxyAgent.shouldNotBeNull()
          agent.agentName shouldBe defaultAgentName
          agent.isConnected shouldBe true
          agent.proxyEndpoint shouldBe "localhost:$AGENT_PORT"
        }

        // The agent stopped with the server, so the proxy dropped its path
        eventually(30.seconds) { scrape(DEFAULT_METRICS_PATH).statusCode() shouldBe 404 }
      }
    }

    "the config file's path, name, and stop timeout replace the defaults" {
      withTestCounter {
        testApplication {
          environment {
            config =
              MapApplicationConfig(
                "prometheus-proxy.agent.proxy" to "localhost:$AGENT_PORT",
                "prometheus-proxy.agent.path" to FILE_PATH,
                "prometheus-proxy.agent.name" to "readingbat-test",
                STOP_TIMEOUT_KEY to "8s",
              )
          }
          application { installPrometheusAgent() }
          startApplication()

          eventually(30.seconds) {
            scrape(FILE_PATH).apply { statusCode() shouldBe 200 }.body() shouldContain COUNTER_NAME
          }
          scrape(DEFAULT_METRICS_PATH).statusCode() shouldBe 404
          application.prometheusProxyAgent.shouldNotBeNull().agentName shouldBe "readingbat-test"
        }

        eventually(30.seconds) { scrape(FILE_PATH).statusCode() shouldBe 404 }
      }
    }
  }

  // A counter in the registry the server serves, removed afterwards so it shows in no other spec's scrape
  private suspend fun withTestCounter(block: suspend () -> Unit) {
    val counter = Counter.builder().name(COUNTER_NAME).help("Test events").register()
    try {
      counter.inc(3.0)
      block()
    } finally {
      PrometheusRegistry.defaultRegistry.unregister(counter)
    }
  }

  private fun scrape(path: String): HttpResponse<String> =
    http.send(
      HttpRequest.newBuilder(URI.create("http://localhost:$SCRAPE_PORT/$path")).build(),
      HttpResponse.BodyHandlers.ofString(),
    )

  private companion object {
    const val COUNTER_NAME = "prometheus_agent_test_events"
    const val FILE_PATH = "readingbat_file_metrics"
    const val STOP_TIMEOUT_KEY = "prometheus-proxy.agent.stop-timeout"

    // Fixed, below the ephemeral range, where a port taken from ServerSocket(0) and bound again later
    // can go to another connection in between. Nothing else in the tests binds them.
    const val SCRAPE_PORT = 11512
    const val AGENT_PORT = 11513
  }
}
