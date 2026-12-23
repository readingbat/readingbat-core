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

package com.readingbat.server.ws

import com.pambrose.common.email.Email
import com.readingbat.common.BrowserSession
import com.readingbat.common.Constants.ADMIN_FUNC
import com.readingbat.common.Endpoints.ADMIN_ENDPOINT
import com.readingbat.common.Endpoints.CHECK_CONTENT_ENDPOINT
import com.readingbat.common.Endpoints.GARBAGE_COLLECTOR_ENDPOINT
import com.readingbat.common.Endpoints.RESET_CONTENT_DSL_ENDPOINT
import com.readingbat.common.Endpoints.SYSTEM_ADMIN_ENDPOINT
import com.readingbat.common.OAuthProvider
import com.readingbat.common.User
import com.readingbat.common.UserPrincipal
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.snapshot
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.pages.AdminPage.contentStatusRows
import com.readingbat.server.FullName
import com.readingbat.server.ReadingBatServer
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.CHECK_CONTENT
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RESET_CONTENT_DSL
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RUN_GC
import com.readingbat.server.ws.PubSubCommandsWs.publishAdminCommand
import com.readingbat.server.ws.WsCommon.LOG_ID
import com.readingbat.withTestApp
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.parameters
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.withTimeout
import kotlinx.html.stream.createHTML
import kotlinx.html.table
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

/** Tests the admin commands that act on content, and what the admin pages say about it. */
class ContentAdminTest : StringSpec() {
  init {
    beforeEach { initTestProperties() }

    "a content reset runs once, and other commands don't wait for it" {
      val resets = CopyOnWriteArrayList<String>()
      val checks = CopyOnWriteArrayList<String>()
      val finish = CompletableDeferred<Unit>()
      LoggingWs.initThreads(
        resetContent = { logId ->
          resets += logId
          finish.await()
        },
        checkContent = { logId -> checks += logId },
      )
      eventually(10.seconds) { LoggingWs.adminCommandFlow.subscriptionCount.value shouldBeGreaterThan 0 }

      try {
        publishAdminCommand(RESET_CONTENT_DSL, "log1")
        eventually(10.seconds) { resets shouldContainExactly ["log1"] }

        publishAdminCommand(CHECK_CONTENT, "log2")
        eventually(10.seconds) { checks shouldContainExactly ["log2"] }
        resets shouldContainExactly ["log1"]
      } finally {
        finish.complete(Unit)
      }
    }

    "the admin pages have a button for each command and no other, and only an admin can send them" {
      withTestApp {
        val tag = System.nanoTime()
        val email = Email("admin-$tag@test.com")
        val user = User.createOAuthUser(FullName("Admin"), email, OAuthProvider.GITHUB, "gh-$tag")
        routing {
          get("/probe/login") {
            call.sessions.set(BrowserSession(id = "session-$tag"))
            call.sessions.set(UserPrincipal(userId = user.userId))
            call.respondText("ok")
          }
        }
        val client = createClient { install(HttpCookies) }
        client.get("/probe/login")

        suspend fun send(endpoint: String) = client.submitForm(endpoint, parameters { append(LOG_ID, "log-$tag") })

        val endpoints = [CHECK_CONTENT_ENDPOINT, RESET_CONTENT_DSL_ENDPOINT, GARBAGE_COLLECTOR_ENDPOINT]
        coroutineScope {
          val sent =
            async(start = UNDISPATCHED) {
              LoggingWs.adminCommandFlow.filter { it.logId == "log-$tag" }.take(endpoints.size).toList()
            }

          send(CHECK_CONTENT_ENDPOINT).bodyAsText() shouldContain "Must be system admin"

          ReadingBatServer.adminUsersRef.store(setOf(email.value))
          try {
            val page = client.get(SYSTEM_ADMIN_ENDPOINT).bodyAsText()
            Regex("""onclick="$ADMIN_FUNC\(.*?, &quot;(/[a-z-]+)&quot;\)""").findAll(page).map { it.groupValues[1] }
              .toList() shouldContainExactly endpoints
            endpoints.forEach { send(it) }

            client.get(ADMIN_ENDPOINT).bodyAsText().also {
              it shouldContain "<td>Challenges:</td>"
              it shouldNotContain "Delete"
            }
          } finally {
            ReadingBatServer.adminUsersRef.store(emptySet())
          }

          withTimeout(10.seconds) { sent.await() }.map { it.command } shouldContainExactly
            [CHECK_CONTENT, RESET_CONTENT_DSL, RUN_GC]
        }
      }
    }

    "the admin pages count the content's challenges, and say what it was built from or that it isn't stored" {
      fun ReadingBatContent.rows() = createHTML().table { contentStatusRows(this@rows) }

      val sources = GitHubTestContent.sources()
      val content = GitHubTestContent.create(sources)
      content.rows() shouldContain "<td>Challenges:</td>"
      content.rows() shouldContain "<td>7</td>"
      content.rows() shouldContain "Not stored in the DBMS"

      val snapshot = content.snapshot()
      val restored = snapshot.toContent(sources).rows()
      restored shouldContain "<td>7</td>"
      restored shouldContain "<td>${snapshot.built}</td>"
      restored shouldContain "<td>sha1</td>"
    }
  }
}
