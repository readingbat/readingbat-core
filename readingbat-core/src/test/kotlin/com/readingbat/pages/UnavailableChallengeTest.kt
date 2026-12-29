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

import com.pambrose.common.email.Email
import com.pambrose.common.util.encode
import com.readingbat.common.BrowserSession
import com.readingbat.common.ClassCode
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.CLASS_SUMMARY_ENDPOINT
import com.readingbat.common.Endpoints.STUDENT_SUMMARY_ENDPOINT
import com.readingbat.common.OAuthProvider
import com.readingbat.common.User
import com.readingbat.common.UserPrincipal
import com.readingbat.dsl.FakeRepoReader
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import com.readingbat.server.FullName
import com.readingbat.server.ServerUtils.fetchUser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.server.testing.testApplication
import io.ktor.server.util.getOrFail

/** Tests the pages that need a challenge's answers when it can't be evaluated and has no old version to show. */
class UnavailableChallengeTest : StringSpec() {
  private fun withBrokenChallenge(block: suspend (HttpClient) -> Unit) {
    initTestProperties()
    TestDatabase.connectAndMigrate()
    val path = "$JAVA_DIR/$BROKEN.java"
    val files = GitHubTestContent.files
    val reader =
      FakeRepoReader().apply {
        push(GitHubTestContent.repo, "sha1", files + (path to files.getValue(path).replace(";", "")))
      }
    val content = GitHubTestContent.create(GitHubTestContent.sources(reader))
    testApplication {
      application { testModule(content) }
      routing {
        get("$LOGIN_PATH/{userId}") {
          call.sessions.set(BrowserSession(id = "session-${System.nanoTime()}"))
          call.sessions.set(UserPrincipal(userId = call.parameters.getOrFail("userId")))
          call.respondText("ok")
        }
        get("$TEACH_PATH/{classCode}") {
          fetchUser().shouldNotBeNull().assignActiveClassCode(ClassCode(call.parameters.getOrFail("classCode")), false)
          call.respondText("ok")
        }
      }
      block(createClient { install(HttpCookies) })
    }
  }

  private fun createUser(name: String): User {
    val tag = System.nanoTime()
    return User.createOAuthUser(FullName(name), Email("$name-$tag@test.com"), OAuthProvider.GITHUB, "gh-$tag")
  }

  init {
    "a challenge that can't be evaluated has a page that says so, and the others work" {
      withBrokenChallenge { client ->
        client.get("$CHALLENGE_ROOT/java/$GROUP/$BROKEN").bodyAsText() shouldContain UNAVAILABLE
        client.get("$CHALLENGE_ROOT/java/$GROUP/StringArrayTest1").bodyAsText() shouldNotContain UNAVAILABLE
      }
    }

    "a teacher's summaries work without it" {
      withBrokenChallenge { client ->
        val teacher = createUser("teacher")
        val student = createUser("student")
        val classCode = ClassCode.newClassCode()
        teacher.addClassCode(classCode, "Class ${classCode.classCode}")
        student.enrollInClass(classCode)
        val code = classCode.classCode
        client.get("$LOGIN_PATH/${teacher.userId}")
        client.get("$TEACH_PATH/$code")

        val studentPage =
          client.get("$STUDENT_SUMMARY_ENDPOINT?lang-type=java&user-id=${student.userId}&class-code=$code").bodyAsText()
        studentPage shouldContain "Student Summary"
        studentPage shouldContain "StringArrayTest1-0"
        studentPage shouldNotContain "$BROKEN-0"

        val classPage =
          client.get("$CLASS_SUMMARY_ENDPOINT?lang-type=java&group-name=$GROUP&class-code=$code").bodyAsText()
        classPage shouldContain "Class Summary"
        classPage shouldContain "StringArrayTest1-0"
        classPage shouldNotContain "$BROKEN-0"
      }
    }
  }

  private companion object {
    const val LOGIN_PATH = "/probe/login"
    const val TEACH_PATH = "/probe/teach"
    const val BROKEN = "StringListTest1"
    const val UNAVAILABLE = "This challenge is unavailable right now."
    val GROUP = "Java Tests".encode()
  }
}
