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

package com.readingbat.kotest

import com.readingbat.common.Constants.CHALLENGE_SRC
import com.readingbat.common.Constants.GROUP_SRC
import com.readingbat.common.Constants.LANG_SRC
import com.readingbat.common.Constants.RESP
import com.readingbat.common.Endpoints
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.FunctionInfo
import com.readingbat.common.KtorProperty
import com.readingbat.common.Property
import com.readingbat.dsl.ChallengeGroup
import com.readingbat.dsl.LanguageGroup
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.posts.AnswerStatus
import com.readingbat.posts.AnswerStatus.Companion.toAnswerStatus
import com.readingbat.posts.ChallengeResults
import com.readingbat.server.Installs.installs
import com.readingbat.server.Locations.locations
import com.readingbat.server.ReadingBatServer
import com.readingbat.server.routes.AdminRoutes.adminRoutes
import com.readingbat.server.routes.staticAssetRoutes
import com.readingbat.server.routes.sysAdminRoutes
import com.readingbat.server.routes.userRoutes
import com.readingbat.server.ws.WsCommon.wsRoutes
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType.Application.FormUrlEncoded
import io.ktor.http.HttpHeaders.ContentType
import io.ktor.http.formUrlEncode
import io.ktor.server.application.Application
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class ChallengeAnswer(val funcInfo: FunctionInfo, val index: Int)

@Suppress("unused")
class ChallengeResult(
  val answerStatus: AnswerStatus,
  val hint: String,
  val index: Int,
  val correctAnswer: String,
)

@Suppress("unused")
object TestSupport {
  inline infix fun ReadingBatContent.forEachLanguage(block: LanguageGroup<*>.() -> Unit) =
    languages.forEach { it.block() }

  inline fun <T : Challenge> LanguageGroup<T>.forEachGroup(block: ChallengeGroup<T>.() -> Unit) =
    challengeGroups.forEach { it.block() }

  // forAll reports each failed challenge by its exception's message alone, so a content repo's CI
  // showed that a challenge failed but not where the exception came from (#127). The rethrown error
  // keeps forAll's summary and carries the first failure as its cause, the rest as suppressed.
  fun <T : Challenge> ChallengeGroup<T>.forEachChallenge(block: suspend Challenge.() -> Unit) =
    run {
      val failures: MutableList<Throwable> = []
      try {
        challenges.forAll {
          runBlocking {
            runCatching { it.block() }.onFailure { e -> failures += e }.getOrThrow()
          }
        }
      } catch (e: AssertionError) {
        if (failures.isEmpty()) throw e
        throw AssertionError(e.message, failures.first()).apply { failures.drop(1).forEach { addSuppressed(it) } }
      }
    }

  fun ChallengeGroup<*>.forEachFuncInfo(block: FunctionInfo.() -> Unit) =
    forEachChallenge {
      functionInfo().block()
    }

  private fun Challenge.formData(): MutableList<Pair<String, String>> =
    [
      LANG_SRC to challengeGroup.languageGroup.languageName.value,
      GROUP_SRC to challengeGroup.groupName.value,
      CHALLENGE_SRC to challengeName.value,
    ]

  private suspend fun Challenge.parseChallengeResults(content: String): List<ChallengeResult> {
    var cnt = 0
    return Json.decodeFromString<JsonArray>(content)
      .map { v ->
        v.jsonArray.let {
          ChallengeResult(
            it[0].jsonPrimitive.int.toAnswerStatus(),
            it[1].jsonPrimitive.content,
            cnt,
            functionInfo().correctAnswers[cnt],
          ).also { cnt++ }
        }
      }
  }

  suspend fun Challenge.answerAllWith(
    engine: ApplicationTestBuilder,
    userResponse: String,
    block: ChallengeResult.() -> Unit,
  ) {
    val content =
      engine.client.post(CHECK_ANSWERS_ENDPOINT) {
        header(ContentType, FormUrlEncoded.toString())
        val data = formData()
        functionInfo().invocations.indices.forEach { data += "$RESP$it" to userResponse }
        setBody(data.formUrlEncode())
      }.bodyAsText()

    parseChallengeResults(content).forAll { it.block() }
  }

  suspend fun Challenge.answerAllWithCorrectAnswer(engine: ApplicationTestBuilder, block: ChallengeResult.() -> Unit) {
    val content =
      engine.client.post(CHECK_ANSWERS_ENDPOINT) {
        header(ContentType, FormUrlEncoded.toString())
        val data = formData()
        functionInfo().invocations.indices.forEach { data += "$RESP$it" to functionInfo().correctAnswers[it] }
        setBody(data.formUrlEncode())
      }.bodyAsText()

    parseChallengeResults(content).forAll { it.block() }
  }

  suspend fun ReadingBatContent.pythonChallenge(
    groupName: String,
    challengeName: String,
    block: FunctionInfo.() -> Unit,
  ) = pythonGroup(groupName).functionInfo(challengeName).apply(block)

  suspend fun ReadingBatContent.javaChallenge(
    groupName: String,
    challengeName: String,
    block: FunctionInfo.() -> Unit,
  ) = javaGroup(groupName).functionInfo(challengeName).apply(block)

  suspend fun ReadingBatContent.kotlinChallenge(
    groupName: String,
    challengeName: String,
    block: FunctionInfo.() -> Unit,
  ) = kotlinGroup(groupName).functionInfo(challengeName).apply(block)

  fun ReadingBatContent.pythonGroup(name: String) = python[name]

  fun ReadingBatContent.javaGroup(name: String) = java[name]

  fun ReadingBatContent.kotlinGroup(name: String) = kotlin[name]

  fun <T : Challenge> ChallengeGroup<T>.challengeByName(name: String) =
    challenges.firstOrNull { it.challengeName.value == name } ?: error("Missing challenge $name")

  suspend fun <T : Challenge> ChallengeGroup<T>.functionInfo(name: String) = challengeByName(name).functionInfo()

  fun FunctionInfo.checkAnswer(index: Int, userResponse: String) =
    runBlocking {
      checkResponse(index, userResponse)
    }

  fun FunctionInfo.answerFor(index: Int) = ChallengeAnswer(this, index)

  suspend fun Challenge.forEachAnswer(block: suspend (ChallengeAnswer) -> Unit) =
    functionInfo().apply {
      (0 until questionCount).toList().forAll { i -> block(ChallengeAnswer(this, i)) }
    }

  infix fun ChallengeAnswer.shouldHaveAnswer(answer: Any) =
    funcInfo.checkAnswer(index, answer.toString()).shouldBeCorrect()

  infix fun ChallengeAnswer.shouldNotHaveAnswer(answer: Any) =
    funcInfo.checkAnswer(index, answer.toString()).shouldBeIncorrect()

  fun ChallengeResults.shouldBeCorrect() = correct.shouldBeTrue()

  fun ChallengeResults.shouldBeIncorrect() = correct.shouldBeFalse()

  fun initTestProperties() {
    Property.IS_PRODUCTION.setProperty("false")
    Property.IS_TESTING.setProperty("true")
    KtorProperty.assignInitialized()
  }

  fun Application.testModule(content: ReadingBatContent, production: Boolean = false) {
    installs(production)

    routing {
      adminRoutes(ReadingBatServer.metrics)
      locations(ReadingBatServer.metrics) { content }
      userRoutes(ReadingBatServer.metrics) { content }
      sysAdminRoutes(ReadingBatServer.metrics) { }
      wsRoutes(ReadingBatServer.metrics) { content }
      staticAssetRoutes()
    }
  }
}
