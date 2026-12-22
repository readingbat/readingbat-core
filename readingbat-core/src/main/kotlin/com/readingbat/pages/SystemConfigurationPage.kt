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

package com.readingbat.pages

import com.pambrose.common.time.format
import com.pambrose.common.util.Version.Companion.versionDesc
import com.readingbat.common.Constants.UNASSIGNED
import com.readingbat.common.Endpoints.ADMIN_PREFS_ENDPOINT
import com.readingbat.common.EnvVar
import com.readingbat.common.FormFields.RETURN_PARAM
import com.readingbat.common.KtorProperty
import com.readingbat.common.Property
import com.readingbat.common.SessionActivites.activeSessions
import com.readingbat.common.TwClasses
import com.readingbat.common.User.Companion.emailCache
import com.readingbat.common.User.Companion.userIdCache
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.dsl.LanguageType.Kotlin
import com.readingbat.dsl.LanguageType.Python
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.agentLaunchId
import com.readingbat.dsl.isContentCachingEnabled
import com.readingbat.dsl.isDbmsEnabled
import com.readingbat.dsl.isMultiServerEnabled
import com.readingbat.dsl.isProduction
import com.readingbat.dsl.isSaveRequestsEnabled
import com.readingbat.pages.AdminPage.contentStatusRows
import com.readingbat.pages.PageUtils.backLink
import com.readingbat.pages.PageUtils.bodyTitle
import com.readingbat.pages.PageUtils.headDefault
import com.readingbat.pages.PageUtils.loadStatusPageDisplay
import com.readingbat.server.GeoInfo.Companion.geoInfoMap
import com.readingbat.server.Intercepts.requestTimingMap
import com.readingbat.server.ReadingBatServer
import com.readingbat.server.ServerUtils.queryParam
import com.readingbat.server.ws.ChallengeWs.answerWsConnections
import com.readingbat.server.ws.ChallengeWs.maxAnswerWsConnections
import io.ktor.server.routing.RoutingContext
import io.prometheus.Agent
import io.prometheus.agent.ktor.prometheusProxyAgent
import kotlinx.html.body
import kotlinx.html.div
import kotlinx.html.h2
import kotlinx.html.h3
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.stream.createHTML
import kotlinx.html.table
import kotlinx.html.td
import kotlinx.html.th
import kotlinx.html.tr
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Generates the system configuration display page at `/config`.
 *
 * Shows a read-only overview of server configuration, system properties, environment variables,
 * active user counts, content source paths, Prometheus agent details, and internal cache sizes.
 */
internal object SystemConfigurationPage {
  fun RoutingContext.systemConfigurationPage(content: ReadingBatContent) =
    createHTML()
      .html {
        head { headDefault() }

        body {
          bodyTitle()

          h2 { +"ReadingBat Configuration" }

          div(classes = "tdPadding") {
            h3 { +"Server Configuration" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                tr {
                  td { +"Core version:" }
                  td { +ReadingBatServer::class.versionDesc() }
                }
                tr {
                  td { +"Site version:" }
                  td { +ReadingBatServer.callerVersion }
                }
                tr {
                  td { +"Server started:" }
                  td { +ReadingBatServer.timeStamp }
                }
                tr {
                  td { +"Server uptime:" }
                  td { +ReadingBatServer.upTime.format(true) }
                }
                tr {
                  td { +"Server Session Id:" }
                  td { +ReadingBatServer.serverSessionId }
                }
                tr {
                  td { +"Ktor port:" }
                  td { +Property.KTOR_PORT.getProperty(UNASSIGNED) }
                }
                tr {
                  td { +"Ktor watch:" }
                  td { +Property.KTOR_WATCH.getProperty(UNASSIGNED) }
                }
                tr {
                  td { +"DSL filename:" }
                  td { +Property.DSL_FILE_NAME.getRequiredProperty() }
                }
                tr {
                  td { +"DSL variable name:" }
                  td { +Property.DSL_VARIABLE_NAME.getRequiredProperty() }
                }
                tr {
                  td { +"Production:" }
                  td { +isProduction().toString() }
                }
                tr {
                  td { +"Postgres enabled:" }
                  td { +isDbmsEnabled().toString() }
                }
                tr {
                  td { +"Multi-server enabled:" }
                  td { +isMultiServerEnabled().toString() }
                }
                tr {
                  td { +"Save requests enabled:" }
                  td { +isSaveRequestsEnabled().toString() }
                }
                tr {
                  td { +"Content caching enabled:" }
                  td { +isContentCachingEnabled().toString() }
                }
                tr {
                  td { +"Cache challenges:" }
                  td { +"${content.cacheChallenges}" }
                }
                tr {
                  td { +"Max history length:" }
                  td { +content.maxHistoryLength.toString() }
                }
                tr {
                  td { +"Max class count:" }
                  td { +content.maxClassCount.toString() }
                }
                tr {
                  td { +"Admin Users:" }
                  td { +ReadingBatServer.adminUsers.joinToString(", ") }
                }
              }
            }

            h3 { +"System Maps" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                [
                  "Request timing map size" to requestTimingMap,
                  "IP Geo map size" to geoInfoMap,
                  "Content map size" to content.contentMap,
                  "User ID cache size" to userIdCache,
                  "User email cache size" to emailCache,
                ]
                  .forEach {
                    tr {
                      td { +it.first }
                      td { +it.second.size.toString() }
                    }
                  }
                tr {
                  td { +"WS connections size/max:" }
                  td { +"${answerWsConnections.size}/$maxAnswerWsConnections" }
                }
                tr {
                  td { +"Challenge cache size:" }
                  val map = content.functionInfoMap
                  val javaCnt = map.filter { it.value.languageType == Java }.count()
                  val pythonCnt = map.filter { it.value.languageType == Python }.count()
                  val kotlinCnt = map.filter { it.value.languageType == Kotlin }.count()
                  td { +"${map.size} (Java: $javaCnt Python: $pythonCnt Kotlin: $kotlinCnt)" }
                }
              }
            }

            h3 { +"Application Properties" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                KtorProperty.values()
                  .filter { it.isADefinedProperty() }
                  .sortedBy { it.propertyName }
                  .forEach {
                    tr {
                      td { +it.name }
                      td { +it.propertyName }
                      td { +it.maskFunc(it) }
                    }
                  }
              }
            }

            h3 { +"System Properties" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                tr {
                  td { +"java.runtime.name" }
                  td { +(System.getProperty("java.runtime.name", UNASSIGNED)) }
                }
                tr {
                  td { +"java.runtime.version" }
                  td { +(System.getProperty("java.runtime.version", UNASSIGNED)) }
                }
                tr {
                  td { +"java.vm.name" }
                  td { +(System.getProperty("java.vm.name", UNASSIGNED)) }
                }
                tr {
                  td { +"java.vm.vendor" }
                  td { +(System.getProperty("java.vm.vendor", UNASSIGNED)) }
                }
              }
            }

            h3 { +"Env Vars" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                EnvVar.entries
                  .sortedBy { it.name }
                  .forEach {
                    tr {
                      td { +it.name }
                      td { +it.maskFunc(it) }
                    }
                  }
              }
            }

            h3 { +"Prometheus Agent" }
            div(classes = TwClasses.INDENT_1EM) {
              // Null while the agent is off: no proxy is set, or it could not start
              val agent = call.application.prometheusProxyAgent
              val proxyEndpoint = agent?.proxyEndpoint
              table {
                tr {
                  td { +"Status:" }
                  td {
                    +when {
                      agent == null -> "Off"
                      proxyEndpoint != null -> "Connected to $proxyEndpoint"
                      else -> "Connecting"
                    }
                  }
                }
                if (agent != null) {
                  tr {
                    td { +"Agent Name:" }
                    td { +agent.agentName }
                  }
                }
                tr {
                  td { +"Agent Version:" }
                  td { +Agent::class.versionDesc() }
                }
                tr {
                  td { +"Metrics agent_id:" }
                  td { +agentLaunchId() }
                }
              }
            }

            h3 { +"Active Users" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                tr {
                  td { +"Active users in the last minute:" }
                  td { +activeSessions(1.minutes).toString() }
                }
                tr {
                  td { +"Active users in the last 15 minutes:" }
                  td { +activeSessions(15.minutes).toString() }
                }
                tr {
                  td { +"Active users in the last hour:" }
                  td { +activeSessions(1.hours).toString() }
                }
                tr {
                  td { +"Active users in the last 24 hours:" }
                  td { +activeSessions(24.hours).toString() }
                }
                tr {
                  td { +"Active users in the last week:" }
                  td { +activeSessions(7.days).toString() }
                }
              }
            }

            h3 { +"Content Configuration" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                tr {
                  td { +"Content last read:" }
                  td { +content.timeStamp }
                }
                tr {
                  td { +"Content read count:" }
                  td { +ReadingBatServer.contentLoadCount.toString() }
                }
                contentStatusRows(content)
              }
            }

            h3 { +"Script Configuration" }
            div(classes = TwClasses.INDENT_1EM) {
              table {
                tr {
                  th { +"Language" }
                  th { +"Source path" }
                  th { +"Repo" }
                }
                tr {
                  td { +"Python" }
                  td { +content.python.srcPath }
                  td { +content.python.repo.toString() }
                }
                tr {
                  td { +"Java" }
                  td { +content.java.srcPath }
                  td { +content.java.repo.toString() }
                }
                tr {
                  td { +"Kotlin" }
                  td { +content.kotlin.srcPath }
                  td { +content.kotlin.repo.toString() }
                }
              }
            }
          }

          backLink("$ADMIN_PREFS_ENDPOINT?$RETURN_PARAM=${queryParam(RETURN_PARAM, "/")}")
          loadStatusPageDisplay()
        }
      }
}
