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
import com.pambrose.common.exposed.upsert
import com.readingbat.common.BrowserSession
import com.readingbat.common.ClassCode
import com.readingbat.common.OAuthProvider
import com.readingbat.common.User
import com.readingbat.common.User.Companion.toUser
import com.readingbat.common.UserPrincipal
import com.readingbat.common.nowInstant
import com.readingbat.dsl.ReturnType.FloatType
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.dsl.readingBatContent
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import com.readingbat.server.FullName
import com.readingbat.server.UserChallengeInfoTable
import com.readingbat.server.userChallengeInfoIndex
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.sessions.sessions
import io.ktor.server.sessions.set
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.core.DatabaseConfig
import org.jetbrains.exposed.v1.core.SqlLogger
import org.jetbrains.exposed.v1.core.Transaction
import org.jetbrains.exposed.v1.core.statements.StatementContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.concurrent.CopyOnWriteArrayList

/** Tests the check marks for completed challenges on the language and group pages. */
class ProgressChecksTest : StringSpec() {
  private val content =
    readingBatContent {
      python {
        for ((group, size) in SIZES) {
          group(group) {
            packageName = "testcontent"
            repeat(size) { i -> challenge("challenge_$i") { returnType = FloatType } }
          }
        }
      }
    }

  private val statements = CopyOnWriteArrayList<String>()

  private val recorder =
    object : SqlLogger {
      override fun log(context: StatementContext, transaction: Transaction) {
        statements += context.sql(transaction)
      }
    }

  private fun challenges(group: String): List<Challenge> = content.python[group].challenges

  private fun createUser(name: String): User {
    val tag = System.nanoTime()
    return User.createOAuthUser(FullName(name), Email("$name-$tag@test.com"), OAuthProvider.GITHUB, "gh-$tag")
  }

  private fun User.answer(challenges: List<Challenge>, isCorrect: Boolean = true) =
    transaction {
      challenges.forEach { challenge ->
        with(UserChallengeInfoTable) {
          upsert(conflictIndex = userChallengeInfoIndex) { row ->
            row[userRef] = userDbmsId
            row[md5] = challenge.md5()
            row[created] = nowInstant()
            row[updated] = nowInstant()
            row[allCorrect] = isCorrect
            row[likeDislike] = 0
            row[answersJson] = "{}"
          }
        }
      }
    }

  /** Runs [block] with a browser that is signed in as [user], or signed out, and teaching [classCode] if there is one. */
  private fun withBrowser(user: User?, classCode: ClassCode? = null, block: suspend HttpClient.() -> Unit) =
    testApplication {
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
      createClient { install(HttpCookies) }.apply {
        get("/probe/login")
        block()
      }
    }

  /** The check marks in each cell of the page at [path] that lists something: G is green, W is white, and . is more. */
  private suspend fun HttpClient.checks(path: String): List<String> =
    get(path).bodyAsText().substringAfterLast("<table").split("<td").filter { "/content/python/" in it }.map { cell ->
      Regex("green-check|white-check|&hellip;").findAll(cell).joinToString("") {
        when (it.value) {
          "green-check" -> "G"
          "white-check" -> "W"
          else -> "."
        }
      }
    }

  /** Returns how many queries [block] makes of the table that says which challenges are completed. */
  private suspend fun progressQueries(block: suspend () -> Unit): Int {
    statements.clear()
    block()
    return statements.count { "FROM user_challenge_info" in it }
  }

  init {
    beforeSpec {
      initTestProperties()
      val url = TestDatabase.connectAndMigrate().url
      // The newest connection is the one the server uses
      Database.connect(url, user = "test", password = "test", databaseConfig = DatabaseConfig { sqlLogger = recorder })
    }

    afterSpec { TestDatabase.connectAndMigrate() }

    "a signed-in user sees a check mark for each completed challenge, up to 12 in a group" {
      val user = createUser("student")
      user.answer(challenges("Thirteen"))
      user.answer(challenges("Twelve"))
      user.answer([challenges("Three")[1]])
      user.answer([challenges("Three")[2]], isCorrect = false)
      createUser("other").answer(challenges("Two"))

      withBrowser(user) {
        // The page lists its groups down each of three columns
        checks("/content/python") shouldContainExactly ["G".repeat(12) + ".", "G", "G".repeat(12), "W"]
        checks("/content/python/Three") shouldContainExactly ["W", "G", "W"]
        checks("/content/python/Two") shouldContainExactly ["W", "W"]
      }
    }

    "a page looks up all of its check marks in one query, and in none if it shows none" {
      val user = createUser("student")
      withBrowser(user) {
        progressQueries { get("/content/python") } shouldBe 1
        progressQueries { get("/content/python/Three") } shouldBe 1
      }
      withBrowser(user = null) {
        progressQueries { get("/content/python") } shouldBe 0
      }

      val classCode = ClassCode.newClassCode().also { user.addClassCode(it, "Progress class") }
      withBrowser(user, classCode) {
        progressQueries { get("/content/python") } shouldBe 0
        progressQueries { get("/content/python/Three") } shouldBe 0
      }
    }

    "a signed-out visitor sees only white check marks" {
      withBrowser(user = null) {
        checks("/content/python") shouldContainExactly ["W", "W", "W", "W"]
        checks("/content/python/Three") shouldContainExactly ["W", "W", "W"]
      }
    }

    "a teacher with an active class sees no check marks" {
      val teacher = createUser("teacher")
      val classCode = ClassCode.newClassCode().also { teacher.addClassCode(it, "Progress class") }
      teacher.answer(challenges("Three"))

      withBrowser(teacher, classCode) {
        checks("/content/python").joinToString("").toList().shouldBeEmpty()
        checks("/content/python/Three").joinToString("").toList().shouldBeEmpty()
      }
    }
  }

  private companion object {
    val SIZES = ["Thirteen" to 13, "Twelve" to 12, "Three" to 3, "Two" to 2]
  }
}
