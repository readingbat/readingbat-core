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

import com.pambrose.common.exposed.upsert
import com.readingbat.common.ClassCode
import com.readingbat.common.Constants.CHALLENGE_SRC
import com.readingbat.common.Constants.GROUP_SRC
import com.readingbat.common.Constants.LANG_SRC
import com.readingbat.common.Constants.NO
import com.readingbat.common.Constants.RESP
import com.readingbat.common.Constants.YES
import com.readingbat.common.Endpoints.CHALLENGE_GROUP_ENDPOINT
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.CLASS_SUMMARY_ENDPOINT
import com.readingbat.common.Endpoints.CLEAR_CHALLENGE_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.CLEAR_GROUP_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.PLAYGROUND_ROOT
import com.readingbat.common.Endpoints.STUDENT_SUMMARY_ENDPOINT
import com.readingbat.common.Endpoints.WS_ROOT
import com.readingbat.common.Endpoints.classSummaryEndpoint
import com.readingbat.common.Endpoints.studentSummaryEndpoint
import com.readingbat.common.FormFields.CHALLENGE_NAME_PARAM
import com.readingbat.common.FormFields.GROUP_NAME_PARAM
import com.readingbat.common.FormFields.LANGUAGE_NAME_PARAM
import com.readingbat.common.User
import com.readingbat.common.WsProtocol
import com.readingbat.common.nowInstant
import com.readingbat.createUser
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.dsl.GitHubTestContent.KOTLIN_DIR
import com.readingbat.dsl.GitHubTestContent.edit
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.pages.ChallengePage.fetchPreviousResponses
import com.readingbat.posts.UserAnswerQueue
import com.readingbat.server.GroupName
import com.readingbat.server.UserAnswerHistoryTable
import com.readingbat.server.userAnswerHistoryIndex
import com.readingbat.server.ws.ChallengeWs.classTargetName
import com.readingbat.server.ws.ChallengeWs.singleServerWsFlow
import com.readingbat.server.ws.PubSubCommandsWs.PubSubTopic
import com.readingbat.withBrowser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart
import io.ktor.http.parameters
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.seconds

/** Tests what works without a challenge that can't be evaluated and has no old version, and clearing answers. */
class UnavailableChallengeTest : StringSpec() {
  private val working = GitHubTestContent.create()

  private val broken =
    GitHubTestContent.files
      .edit("$JAVA_DIR/$BROKEN.java") { it.replace(";", "") }
      .edit("$KOTLIN_DIR/$BROKEN_KT.kt") { it.replace("arrayOf(", "noSuchFunction(") }
      .let { GitHubTestContent.create(GitHubTestContent.sources(GitHubTestContent.reader(it))) }

  private val brokenChallenge = working.java[GROUP_NAME][BROKEN]
  private val otherChallenge = working.java[GROUP_NAME][OTHER]
  private val otherGroupChallenge = working.kotlin[KOTLIN_GROUP_NAME][OTHER_KT]
  private val answered = [brokenChallenge, otherChallenge, otherGroupChallenge]

  /** A teacher, and a student in the teacher's class who has answered these challenges while they worked. */
  private inner class Classroom {
    val teacher = createUser("teacher")
    val student = createUser("student")
    val classCode = ClassCode.newClassCode()

    init {
      teacher.addClassCode(classCode, "Class ${classCode.classCode}")
      student.enrollInClass(classCode)
      answerAll(student)
    }
  }

  private fun answerAll(user: User) =
    withBrowser(working, user) {
      for (challenge in answered) {
        answer(challenge, challenge.functionInfo().correctAnswers.dropLast(1) + "wrong")
      }
    }

  private suspend fun HttpClient.answer(challenge: Challenge, answers: List<String>) =
    submitForm(
      CHECK_ANSWERS_ENDPOINT,
      parameters {
        append(LANG_SRC, challenge.languageName.value)
        append(GROUP_SRC, challenge.groupName.value)
        append(CHALLENGE_SRC, challenge.challengeName.value)
        answers.forEachIndexed { i, answer -> append("$RESP$i", answer) }
      },
    )

  /** Asks for live updates at [path] as the page's script does, and returns them all. */
  private suspend fun HttpClient.liveUpdates(path: String): List<JsonObject> {
    val updates: MutableList<JsonObject> = []
    withTimeout(30.seconds) {
      webSocket("$WS_ROOT$path") {
        send(Frame.Text("update"))
        for (frame in incoming) {
          if (frame is Frame.Text) updates += Json.parseToJsonElement(frame.readText()).jsonObject
        }
        // Without the server's own reason, the connection was cut off, which can lose the last updates
        closeReason.await()?.knownReason shouldBe CloseReason.Codes.GOING_AWAY
      }
    }
    return updates
  }

  private fun JsonObject.challengeName() = getValue(WsProtocol.CHALLENGE_NAME_FIELD).jsonPrimitive.content

  /** The challenge that this update from a summary is for, with the results it sends. */
  private fun JsonObject.results() =
    challengeName() to getValue(WsProtocol.RESULTS_FIELD).jsonArray.map { it.jsonPrimitive.content }

  /** Clears the answers to the Java group, and returns where that leads. */
  private suspend fun HttpClient.clearGroupAnswers() =
    submitForm(
      CLEAR_GROUP_ANSWERS_ENDPOINT,
      parameters {
        append(LANGUAGE_NAME_PARAM, Java.languageName.value)
        append(GROUP_NAME_PARAM, GROUP_NAME)
      },
    ).headers["Location"].orEmpty()

  /** Clears the answers to [challenge], and returns where that leads. */
  private suspend fun HttpClient.clearAnswers(challenge: Challenge) =
    submitForm(
      CLEAR_CHALLENGE_ANSWERS_ENDPOINT,
      parameters {
        append(LANGUAGE_NAME_PARAM, challenge.languageName.value)
        append(GROUP_NAME_PARAM, challenge.groupName.value)
        append(CHALLENGE_NAME_PARAM, challenge.challengeName.value)
      },
    ).headers["Location"].orEmpty()

  /** Checks that these are the only challenges that this user has anything saved for. */
  private suspend fun User.shouldHaveAnswersTo(vararg challenges: Challenge) {
    invocations() shouldContainExactlyInAnyOrder
      challenges.flatMap { challenge -> challenge.functionInfo().invocations.map { challenge.md5(it) } }
    // What fills in the page again is saved with the check mark and the like
    answered.filter { fetchPreviousResponses(this, it).isNotEmpty() } shouldContainExactly challenges.toList()
  }

  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "a challenge that can't be evaluated has a page that says so, and the others work" {
      withBrowser(broken, user = null) {
        val page = get("$CHALLENGE_ROOT/java/$GROUP/$BROKEN").bodyAsText()
        page shouldContain UNAVAILABLE
        page shouldContain """<a href="$CHALLENGE_ROOT/java/$GROUP_NAME/$OTHER">next</a>"""
        get("$CHALLENGE_ROOT/java/$GROUP/$OTHER").bodyAsText() shouldNotContain UNAVAILABLE
      }
    }

    "its Playground page says so too, and the others work" {
      withBrowser(broken, user = null) {
        val page = get("$PLAYGROUND_ROOT/$KOTLIN_GROUP/$BROKEN_KT").bodyAsText()
        page shouldContain UNAVAILABLE
        page shouldNotContain PLAYGROUND
        // The links lead to the other challenges' own pages
        page shouldContain """<a href="$CHALLENGE_ROOT/kotlin/$KOTLIN_GROUP_NAME/$OTHER_KT">prev</a>"""

        val other = get("$PLAYGROUND_ROOT/$KOTLIN_GROUP/$OTHER_KT").bodyAsText()
        other shouldNotContain UNAVAILABLE
        other shouldContain PLAYGROUND
      }
    }

    "a teacher's summaries work without it" {
      with(Classroom()) {
        withBrowser(broken, teacher, classCode) {
          val studentPage = get(studentSummaryEndpoint(classCode, Java.languageName, student)).bodyAsText()
          studentPage shouldContain "Student Summary"
          studentPage shouldContain "$OTHER-0"
          studentPage shouldNotContain "$BROKEN-0"

          val classPage = get(classSummaryEndpoint(classCode, Java.languageName, GroupName(GROUP_NAME))).bodyAsText()
          classPage shouldContain "Class Summary"
          classPage shouldContain "$OTHER-0"
          classPage shouldNotContain "$BROKEN-0"
        }
      }
    }

    "live updates skip it and send the others" {
      with(Classroom()) {
        val summaries =
          [
            "$STUDENT_SUMMARY_ENDPOINT/java/${student.userId}/$classCode",
            "$CLASS_SUMMARY_ENDPOINT/java/$GROUP/$classCode",
          ]
        val group = "$CHALLENGE_GROUP_ENDPOINT/java/$GROUP/$classCode"
        val names = working.java[GROUP_NAME].challenges.map { it.challengeName.value }
        val results = [YES, YES, NO]

        withBrowser(working, teacher, classCode) {
          for (path in summaries) {
            liveUpdates(path).map { it.results() } shouldContainExactlyInAnyOrder [BROKEN to results, OTHER to results]
          }
          liveUpdates(group).map { it.challengeName() } shouldContainExactlyInAnyOrder names
        }

        withBrowser(broken, teacher, classCode) {
          for (path in summaries) {
            liveUpdates(path).map { it.results() } shouldContainExactly [OTHER to results]
          }
          liveUpdates(group).map { it.challengeName() } shouldContainExactlyInAnyOrder names - BROKEN
        }
      }
    }

    "clearing a group's answers deletes them all, and no others" {
      with(Classroom()) {
        val classmate = createUser("classmate").also { answerAll(it) }
        student.shouldHaveAnswersTo(brokenChallenge, otherChallenge, otherGroupChallenge)

        withBrowser(broken, student) { clearGroupAnswers() shouldContain "Answers+cleared" }

        student.shouldHaveAnswersTo(otherGroupChallenge)
        classmate.shouldHaveAnswersTo(brokenChallenge, otherChallenge, otherGroupChallenge)
      }
    }

    "clearing the answers to it deletes only those" {
      with(Classroom()) {
        withBrowser(broken, student) { clearAnswers(brokenChallenge) shouldContain "Answers+cleared" }

        student.shouldHaveAnswersTo(otherChallenge, otherGroupChallenge)
      }
    }

    "a save that is still running when its answers are cleared doesn't bring them back" {
      with(Classroom()) {
        val invocation = otherChallenge.functionInfo().invocations.first()
        val historyMd5 = otherChallenge.md5(invocation)
        val hasRead = CompletableDeferred<Unit>()
        val canWrite = CountDownLatch(1)
        coroutineScope {
          launch(Dispatchers.IO) {
            // Reads the history and writes it back, as a save does, but not before the answers have been cleared
            UserAnswerQueue.submitForUser(student.userDbmsId) {
              transaction {
                val history = student.answerHistoryInTransaction(historyMd5, invocation)
                hasRead.complete(Unit)
                canWrite.await()
                UserAnswerHistoryTable.upsert(conflictIndex = userAnswerHistoryIndex) { row ->
                  row[userRef] = student.userDbmsId
                  row[md5] = historyMd5
                  row[this.invocation] = invocation.value
                  row[updated] = nowInstant()
                  row[correct] = history.correct
                  row[incorrectAttempts] = history.incorrectAttempts
                  row[historyJson] = Json.encodeToString(history.answers)
                }
              }
            }
          }
          hasRead.await()
          val clear = launch(Dispatchers.IO) { student.clearAnswers([otherChallenge]) }
          // If the clear waits for the save, as it should, it can't finish yet
          withTimeoutOrNull(1.seconds) { clear.join() }
          canWrite.countDown()
        }
        student.shouldHaveAnswersTo(brokenChallenge, otherGroupChallenge)
      }
    }

    "a teacher's group page counts the students who have given an answer as having started" {
      with(Classroom()) {
        // The number of questions in each challenge, and then of students who started it
        fun countsShouldBe(vararg counts: String) =
          withBrowser(working, teacher, classCode) {
            liveUpdates("$CHALLENGE_GROUP_ENDPOINT/java/$GROUP/$classCode")
              .map { it.getValue(WsProtocol.MSG_FIELD).jsonPrimitive.content.trim().take(6) }
              .shouldContainExactly(counts.toList())
          }
        countsShouldBe("(3 | 1", "(3 | 1", "(4 | 0")

        withBrowser(working, student) { clearGroupAnswers() }
        countsShouldBe("(3 | 0", "(3 | 0", "(4 | 0")

        // What the page sends when a student leaves an empty box
        withBrowser(working, student) { answer(otherChallenge, ["", "", ""]) }
        student.shouldHaveAnswersTo(otherChallenge, otherGroupChallenge)
        countsShouldBe("(3 | 0", "(3 | 0", "(4 | 0")
      }
    }

    "a teacher who is watching a challenge sees its answers cleared" {
      with(Classroom()) {
        withBrowser(working, teacher, classCode) {}
        val target = classTargetName(classCode, otherChallenge.md5())

        coroutineScope {
          val updates =
            async(start = CoroutineStart.UNDISPATCHED) {
              withTimeout(30.seconds) { singleServerWsFlow.filter { it.target == target }.take(4).toList() }
            }
          withBrowser(working, student) { clearAnswers(otherChallenge) }

          // One for each answer, and one for the like
          updates.await()
            .filter { it.pubSubTopic == PubSubTopic.USER_ANSWERS }
            .map { Json.parseToJsonElement(it.jsonArgs).jsonObject.getValue(WsProtocol.HISTORY_FIELD).jsonObject }
            .map {
              it.getValue(WsProtocol.INVOCATION_FIELD).jsonPrimitive.content to it.getValue(WsProtocol.ANSWERS_FIELD)
            }
            .shouldContainExactlyInAnyOrder(
              otherChallenge.functionInfo().invocations.map { it.value to JsonPrimitive("") },
            )
        }
      }
    }
  }

  private companion object {
    const val GROUP_NAME = "Java Tests"
    const val KOTLIN_GROUP_NAME = "Kotlin Tests"
    const val BROKEN = "StringListTest1"
    const val OTHER = "StringArrayTest1"
    const val BROKEN_KT = "StringArrayKtTest1"
    const val OTHER_KT = "StringArrayKtTest2"
    const val UNAVAILABLE = "This challenge is unavailable right now."
    const val PLAYGROUND = "class=kotlin-code"
    val GROUP = GROUP_NAME.encodeURLPathPart()
    val KOTLIN_GROUP = KOTLIN_GROUP_NAME.encodeURLPathPart()
  }
}
