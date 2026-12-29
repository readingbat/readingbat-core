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

package com.readingbat.common

import com.pambrose.common.dsl.PrometheusDsl.counter
import com.pambrose.common.dsl.PrometheusDsl.gauge
import com.pambrose.common.dsl.PrometheusDsl.summary
import com.pambrose.common.metrics.SamplerGaugeCollector
import com.readingbat.common.SessionActivites.activeSessions
import com.readingbat.common.User.Companion.emailCache
import com.readingbat.common.User.Companion.userIdCache
import com.readingbat.dsl.agentLaunchId
import com.readingbat.server.GeoInfo.Companion.geoInfoMap
import com.readingbat.server.Intercepts.requestTimingMap
import com.readingbat.server.ws.ChallengeWs.answerWsConnections
import io.prometheus.metrics.instrumentation.jvm.JvmMetrics
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Prometheus metrics definitions for monitoring the ReadingBat application.
 *
 * Tracks request counts by language and endpoint, WebSocket connection activity,
 * cache sizes, active user counts, and timing for content loading and challenge parsing.
 * All metrics carry an `agent_id` label, the server process's id, which tells apart the replicas
 * whose series a consolidated proxy path joins.
 */
class Metrics {
  // /reset call count
  val contentLoadedCount =
    counter {
      name("content_loaded_count")
      help("Content loaded count")
      labelNames(AGENT_ID)
    }

  // Builds of changed content that failed, which leave the server on its previous content
  val contentBuildFailedCount =
    counter {
      name("content_build_failed_count")
      help("Content build failed count")
      labelNames(AGENT_ID)
    }

  // Challenges the server couldn't evaluate after loading content, which it serves without their answers
  val challengeEvaluationFailedCount =
    counter {
      name("challenge_evaluation_failed_count")
      help("Challenge evaluation failed count")
      labelNames(AGENT_ID)
    }

  // Language page count
  val languageGroupRequestCount =
    counter {
      name("language_group_request_count")
      help("Language group request count")
      labelNames(AGENT_ID, HTTP_METHOD, LANG_TYPE, AUTHENTICATED)
    }

  // Challenge group page count
  val challengeGroupRequestCount =
    counter {
      name("challenge_group_request_count")
      help("Challenge group request count")
      labelNames(AGENT_ID, HTTP_METHOD, LANG_TYPE, AUTHENTICATED)
    }

  // Challenge page count
  val challengeRequestCount =
    counter {
      name("challenge_request_count")
      help("Challenge request count")
      labelNames(AGENT_ID, HTTP_METHOD, LANG_TYPE, AUTHENTICATED)
    }

  // Playground page count
  val playgroundRequestCount =
    counter {
      name("playground_request_count")
      help("Playground group request count")
      labelNames(AGENT_ID, HTTP_METHOD, AUTHENTICATED)
    }

  // Page generation time
  private val endpointRequestDuration =
    summary {
      name("endpoint_request_duration")
      help("Endpoint request duration")
      labelNames(AGENT_ID, ENDPOINT_NAME)
    }

  // Time spent downloading a repo's archive from GitHub
  val githubDirectoryReadDuration =
    summary {
      name("github_directory_read_duration_seconds")
      help("GitHub repo archive download duration in seconds")
      labelNames(AGENT_ID)
    }

  // Time to read file from github
  val challengeRemoteReadDuration =
    summary {
      name("challenge_remote_read_duration_seconds")
      help("Challenge remote read duration in seconds")
      labelNames(AGENT_ID)
    }

  // Time to parse a program by language
  val challengeParseDuration =
    summary {
      name("challenge_parse_duration_seconds")
      help("Challenge parse duration in seconds")
      labelNames(AGENT_ID, LANG_TYPE)
    }

  val wsStudentAnswerCount =
    counter {
      name("ws_student_answer_count")
      help("WS Student answer count")
      labelNames(AGENT_ID)
    }

  val wsClassStatisticsCount =
    counter {
      name("ws_class_statistics_count")
      help("WS Class statistics count")
      labelNames(AGENT_ID)
    }

  val wsClassSummaryCount =
    counter {
      name("ws_class_summary_count")
      help("WS Class summary count")
      labelNames(AGENT_ID)
    }

  val wsStudentSummaryCount =
    counter {
      name("ws_student_summary_count")
      help("WS Student summary count")
      labelNames(AGENT_ID)
    }

  val wsStudentAnswerGauge =
    gauge {
      name("ws_student_answer_gauge")
      help("WS Student answer gauge")
      labelNames(AGENT_ID)
    }

  val wsClassStatisticsGauge =
    gauge {
      name("ws_class_statistics_gauge")
      help("WS Class statistics gauge")
      labelNames(AGENT_ID)
    }

  val wsClassSummaryGauge =
    gauge {
      name("ws_class_summary_gauge")
      help("WS Class summary gauge")
      labelNames(AGENT_ID)
    }

  val wsStudentSummaryGauge =
    gauge {
      name("ws_student_summary_gauge")
      help("WS Student summary gauge")
      labelNames(AGENT_ID)
    }

  val wsStudentAnswerResponseCount =
    counter {
      name("ws_student_answer_response_count")
      help("WS Student answer response count")
      labelNames(AGENT_ID)
    }

  val wsClassSummaryResponseCount =
    counter {
      name("ws_class_summary_response_count")
      help("WS Class summary response count")
      labelNames(AGENT_ID)
    }

  val wsClassStatisticsResponseCount =
    counter {
      name("ws_class_statistics_response_count")
      help("WS Class statistics response count")
      labelNames(AGENT_ID)
    }

  /** Initializes sampler gauges that periodically report cache sizes and active session counts. */
  fun init(contentSource: () -> com.readingbat.dsl.ReadingBatContent) {
    // JVM heap, GC, thread and class-loading collectors. Until these existed the only memory signal
    // this server produced was the OOM itself. Heap that fails to fall back after a GC is the symptom
    // to watch. Registered in the 1.x PrometheusRegistry because that is the registry the embedded
    // Prometheus agent serves -- anything in the old 0.x CollectorRegistry is never scraped. JvmMetrics
    // guards against double registration internally.
    JvmMetrics.builder().register()

    gauge {
      name("server_start_time_seconds")
      labelNames(AGENT_ID)
      help("Server start time in seconds")
    }.labelValues(agentLaunchId()).set(System.currentTimeMillis() / 1000.0) // 1.x dropped setToCurrentTime()

    SamplerGaugeCollector(
      "request_timing_map_size",
      "Request timing map size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { requestTimingMap.size.toDouble() },
    )

    SamplerGaugeCollector(
      "geo_map_size",
      "IP Geo map size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { geoInfoMap.size.toDouble() },
    )

    SamplerGaugeCollector(
      "content_map_size",
      "Content map size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { contentSource().contentMap.size.toDouble() },
    )

    SamplerGaugeCollector(
      "user_id_cache_size",
      "User ID cache size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { userIdCache.size.toDouble() },
    )

    SamplerGaugeCollector(
      "user_email_cache_size",
      "User email cache size size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { emailCache.size.toDouble() },
    )

    SamplerGaugeCollector(
      "sources_cache_size",
      "Sources cache size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { contentSource().functionInfoMap.size.toDouble() },
    )

    SamplerGaugeCollector(
      "websocket_connection_list_size",
      "Websocket connection list size",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { answerWsConnections.size.toDouble() },
    )

    SamplerGaugeCollector(
      "active_users_1min_count",
      "Active users in last 1 min count",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { activeSessions(1.minutes).toDouble() },
    )

    SamplerGaugeCollector(
      "active_users_15mins_count",
      "Active users in last 15 mins count",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { activeSessions(15.minutes).toDouble() },
    )

    SamplerGaugeCollector(
      "active_users_60mins_count",
      "Active users in last 60 mins count",
      labelNames = [AGENT_ID],
      labelValues = [agentLaunchId()],
      data = { activeSessions(1.hours).toDouble() },
    )
  }

  /** Measures and records the duration of an endpoint request for Prometheus monitoring. */
  suspend fun measureEndpointRequest(endpoint: String, body: suspend () -> Unit) {
    val timer = endpointRequestDuration.labelValues(agentLaunchId(), endpoint).startTimer()
    try {
      body()
    } finally {
      timer.observeDuration()
    }
  }

  companion object {
    private const val AGENT_ID = "agent_id"
    private const val HTTP_METHOD = "http_method"
    private const val LANG_TYPE = "lang_type"
    private const val ENDPOINT_NAME = "endpoint_name"
    private const val AUTHENTICATED = "authenticated"

    const val GET = "get"
    const val POST = "post"
  }
}
