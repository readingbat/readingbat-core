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

package com.readingbat.server.routes

import com.pambrose.common.response.respondWith
import com.readingbat.common.Endpoints.CHECK_CONTENT_ENDPOINT
import com.readingbat.common.Endpoints.GARBAGE_COLLECTOR_ENDPOINT
import com.readingbat.common.Endpoints.RESET_CONTENT_DSL_ENDPOINT
import com.readingbat.common.Metrics
import com.readingbat.dsl.InvalidRequestException
import com.readingbat.server.ServerUtils.authenticateAdminUser
import com.readingbat.server.ServerUtils.fetchUser
import com.readingbat.server.ServerUtils.paramMap
import com.readingbat.server.ServerUtils.post
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.CHECK_CONTENT
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RESET_CONTENT_DSL
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RUN_GC
import com.readingbat.server.ws.PubSubCommandsWs.publishAdminCommand
import com.readingbat.server.ws.WsCommon.LOG_ID
import io.ktor.server.routing.Routing

/**
 * Registers system administrator routes for managing content and server operations.
 *
 * Endpoints include checking the content for changes, rebuilding it, and invoking the garbage
 * collector. All operations require admin authentication and publish progress messages to the
 * logging WebSocket via [com.readingbat.server.ws.PubSubCommandsWs].
 */
fun Routing.sysAdminRoutes(metrics: Metrics) {
  fun postCommand(endpoint: String, command: AdminCommand) =
    post(endpoint, metrics) {
      respondWith {
        val user = fetchUser()
        val logId = call.paramMap()[LOG_ID] ?: throw InvalidRequestException("Missing log id")
        authenticateAdminUser(user) {
          publishAdminCommand(command, logId)
          ""
        }
      }
    }

  postCommand(CHECK_CONTENT_ENDPOINT, CHECK_CONTENT)
  postCommand(RESET_CONTENT_DSL_ENDPOINT, RESET_CONTENT_DSL)
  postCommand(GARBAGE_COLLECTOR_ENDPOINT, RUN_GC)
}
