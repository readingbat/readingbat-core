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

import com.pambrose.common.util.encode
import com.readingbat.common.ClassCode
import com.readingbat.common.Constants.CHALLENGE_SRC
import com.readingbat.common.Constants.GROUP_SRC
import com.readingbat.common.Constants.LANG_SRC
import com.readingbat.common.Constants.NO
import com.readingbat.common.Constants.RESP
import com.readingbat.common.Constants.UNANSWERED
import com.readingbat.common.Constants.YES
import com.readingbat.common.Endpoints.CHALLENGE_GROUP_ENDPOINT
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.CLASS_SUMMARY_ENDPOINT
import com.readingbat.common.Endpoints.CLEAR_GROUP_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.PLAYGROUND_ROOT
import com.readingbat.common.Endpoints.STUDENT_SUMMARY_ENDPOINT
import com.readingbat.common.Endpoints.WS_ROOT
import com.readingbat.common.Endpoints.classSummaryEndpoint
import com.readingbat.common.Endpoints.studentSummaryEndpoint
import com.readingbat.common.User
import com.readingbat.common.WsProtocol
import com.readingbat.createUser
import com.readingbat.dsl.FakeRepoReader
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.dsl.GitHubTestContent.KOTLIN_DIR
import com.readingbat.dsl.GitHubTestContent.edit
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.server.GroupName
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
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.apache.commons.text.StringEscapeUtils.unescapeHtml4
import kotlin.time.Duration.Companion.seconds

/** Tests what works without a challenge that can't be evaluated and has no old version to show. */
class UnavailableChallengeTest : StringSpec() {
  private val working = GitHubTestContent.create()

  private fun brokenContent() =
    FakeRepoReader()
      .apply {
        val files =
          GitHubTestContent.files
            .edit("$JAVA_DIR/$BROKEN.java") { it.replace(";", "") }
            .edit("$KOTLIN_DIR/$BROKEN_KT.kt") { it.replace("arrayOf(", "noSuchFunction(") }
        push(GitHubTestContent.repo, "sha1", files)
      }
      .let { GitHubTestContent.create(GitHubTestContent.sources(it)) }

  private val brokenChallenge = working.java[GROUP_NAME][BROKEN]
  private val otherChallenge = working.java[GROUP_NAME][OTHER]
  private val otherGroupChallenge = working.kotlin["Kotlin Tests"][OTHER_KT]

  /** A teacher, and a student in the teacher's class who has answered these challenges while they worked. */
  private inner class Classroom {
    val teacher = createUser("teacher")
    val student = createUser("student")
    val classCode = ClassCode.newClassCode()

    init {
      teacher.addClassCode(classCode, "Class ${classCode.classCode}")
      student.enrollInClass(classCode)
      withBrowser(working, student) {
        for (challenge in [brokenChallenge, otherChallenge, otherGroupChallenge]) {
          answer(challenge, challenge.functionInfo().correctAnswers.dropLast(1) + "wrong")
        }
      }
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
      }
    }
    return updates
  }

  private fun JsonObject.text(field: String) = getValue(field).jsonPrimitive.content

  private fun JsonObject.results() = getValue(WsProtocol.RESULTS_FIELD).jsonArray.map { it.jsonPrimitive.content }

  /** Submits the form on the [page] that clears a group's answers, as its button does. */
  private suspend fun HttpClient.clearGroupAnswers(page: String): String {
    val form = page.substringAfter("action=\"$CLEAR_GROUP_ANSWERS_ENDPOINT\"").substringBefore("</form>")
    val fields = Regex("""name="([^"]*)" value="([^"]*)"""").findAll(form).map { it.destructured }
    return submitForm(
      CLEAR_GROUP_ANSWERS_ENDPOINT,
      parameters { fields.forEach { (name, value) -> append(name, unescapeHtml4(value)) } },
    ).headers["Location"].orEmpty()
  }

  /** What the class sees of each answer that this user gave to [challenge]. */
  private suspend fun User.results(challenge: Challenge) =
    challenge.functionInfo().invocations.map {
      val history = answerHistory(challenge.md5(it), it)
      if (history.correct)
        YES
        else if (history.incorrectAttempts > 0)
          NO
          else
          UNANSWERED
    }

  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "a challenge that can't be evaluated has a page that says so, and the others work" {
      withBrowser(brokenContent(), user = null) {
        val broken = get("$CHALLENGE_ROOT/java/$GROUP/$BROKEN").bodyAsText()
        broken shouldContain UNAVAILABLE
        broken shouldContain """<a href="$CHALLENGE_ROOT/java/$GROUP_NAME/$OTHER">next</a>"""
        get("$CHALLENGE_ROOT/java/$GROUP/$OTHER").bodyAsText() shouldNotContain UNAVAILABLE
      }
    }

    "its Playground page says so too, and the others work" {
      withBrowser(brokenContent(), user = null) {
        val broken = get("$PLAYGROUND_ROOT/$KOTLIN_GROUP/$BROKEN_KT").bodyAsText()
        broken shouldContain UNAVAILABLE
        broken shouldNotContain PLAYGROUND
        // The links lead to the other challenges' own pages
        broken shouldContain """<a href="$CHALLENGE_ROOT/kotlin/Kotlin Tests/$OTHER_KT">prev</a>"""

        val other = get("$PLAYGROUND_ROOT/$KOTLIN_GROUP/$OTHER_KT").bodyAsText()
        other shouldNotContain UNAVAILABLE
        other shouldContain PLAYGROUND
      }
    }

    "a teacher's summaries work without it" {
      with(Classroom()) {
        withBrowser(brokenContent(), teacher, classCode) {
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
        val paths =
          [
            "$STUDENT_SUMMARY_ENDPOINT/java/${student.userId}/$classCode",
            "$CLASS_SUMMARY_ENDPOINT/java/${GROUP_NAME.encodeURLPathPart()}/$classCode",
            "$CHALLENGE_GROUP_ENDPOINT/java/${GROUP_NAME.encodeURLPathPart()}/$classCode",
          ]

        suspend fun HttpClient.updates() = paths.map { path -> liveUpdates(path) }

        fun List<JsonObject>.names() = map { it.text(WsProtocol.CHALLENGE_NAME_FIELD) }

        withBrowser(working, teacher, classCode) {
          val (studentSummary, classSummary, group) = updates()
          studentSummary.names() shouldContainExactlyInAnyOrder [BROKEN, OTHER]
          classSummary.names() shouldContainExactlyInAnyOrder [BROKEN, OTHER]
          group.names() shouldContainExactlyInAnyOrder
            working.java[GROUP_NAME].challenges.map { it.challengeName.value }
        }

        withBrowser(brokenContent(), teacher, classCode) {
          val (studentSummary, classSummary, group) = updates()
          studentSummary.names() shouldContainExactly [OTHER]
          studentSummary.single().results() shouldContainExactly [YES, YES, NO]
          classSummary.names() shouldContainExactly [OTHER]
          classSummary.single().results() shouldContainExactly [YES, YES, NO]
          group.names() shouldContainExactlyInAnyOrder
            working.java[GROUP_NAME].challenges.map { it.challengeName.value } - BROKEN
        }
      }
    }

    "clearing a group's answers clears the ones to it too" {
      with(Classroom()) {
        student.results(brokenChallenge) shouldContainExactly [YES, YES, NO]
        student.results(otherChallenge) shouldContainExactly [YES, YES, NO]

        withBrowser(brokenContent(), student) {
          val location = clearGroupAnswers(get("$CHALLENGE_ROOT/java/$GROUP").bodyAsText())
          location shouldContain "Answers+cleared"
        }

        student.results(otherChallenge) shouldContainExactly [UNANSWERED, UNANSWERED, UNANSWERED]
        student.results(brokenChallenge) shouldContainExactly [UNANSWERED, UNANSWERED, UNANSWERED]
        student.results(otherGroupChallenge).first() shouldBe YES
      }
    }
  }

  private companion object {
    const val GROUP_NAME = "Java Tests"
    const val BROKEN = "StringListTest1"
    const val OTHER = "StringArrayTest1"
    const val BROKEN_KT = "StringArrayKtTest1"
    const val OTHER_KT = "StringArrayKtTest2"
    const val UNAVAILABLE = "This challenge is unavailable right now."
    const val PLAYGROUND = "class=kotlin-code"
    val GROUP = GROUP_NAME.encode()
    val KOTLIN_GROUP = "Kotlin Tests".encode()
  }
}
