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

package com.readingbat

import com.pambrose.common.email.Email
import com.readingbat.common.BrowserSession
import com.readingbat.common.ClassCode
import com.readingbat.common.OAuthProvider
import com.readingbat.common.User
import com.readingbat.common.User.Companion.toUser
import com.readingbat.common.UserPrincipal
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.ReturnType.FloatType
import com.readingbat.dsl.readingBatContent
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import com.readingbat.server.FullName
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.get
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication

fun withTestApp(block: suspend ApplicationTestBuilder.() -> Unit) {
  initTestProperties()
  TestDatabase.connectAndMigrate()
  TestData.readTestContent()
    .also { testContent ->
      testApplication {
        application { testModule(testContent) }
        block()
      }
    }
}

/**
 * Runs [block] with a browser on a server with [content]. It is signed in as [user], or signed out, and teaching
 * [classCode] if there is one. The database has to be connected already.
 */
fun withBrowser(
  content: ReadingBatContent,
  user: User?,
  classCode: ClassCode? = null,
  block: suspend HttpClient.() -> Unit,
) = testApplication {
  application { testModule(content) }
  val session = BrowserSession(id = "session-${System.nanoTime()}")
  routing {
    get("/probe/login") {
      call.sessions.set(session)
      if (user != null)
        call.sessions.set(UserPrincipal(userId = user.userId))
      if (user != null && classCode != null)
        user.userId.toUser(session).assignActiveClassCode(classCode, false)
      call.respondText("ok")
    }
  }
  createClient {
    install(HttpCookies)
    install(WebSockets)
  }.apply {
    get("/probe/login")
    block()
  }
}

/** Creates a user whose email address no other user has. */
fun createUser(name: String): User {
  val tag = System.nanoTime()
  return User.createOAuthUser(FullName(name), Email("$name-$tag@test.com"), OAuthProvider.GITHUB, "gh-$tag")
}

/** Content with Python groups of these names and sizes, whose challenges have no source files. */
fun pythonContent(sizes: List<Pair<String, Int>>): ReadingBatContent =
  readingBatContent {
    python {
      for ((group, size) in sizes) {
        group(group) {
          packageName = "testcontent"
          repeat(size) { i -> challenge("challenge_$i") { returnType = FloatType } }
        }
      }
    }
  }
