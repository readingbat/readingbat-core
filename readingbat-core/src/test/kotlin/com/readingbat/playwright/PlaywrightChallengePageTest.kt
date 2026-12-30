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

package com.readingbat.playwright

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.readingbat.TestData
import com.readingbat.TestData.GROUP_NAME
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.Endpoints.LIKE_DISLIKE_ENDPOINT
import com.readingbat.common.ParameterIds.LIKE_CLEAR
import com.readingbat.common.ParameterIds.LIKE_COLOR
import com.readingbat.common.ParameterIds.LIKE_SPINNER_ID
import com.readingbat.common.ParameterIds.LIKE_STATUS_ID
import com.readingbat.common.ParameterIds.SPINNER_ID
import com.readingbat.common.ParameterIds.STATUS_ID
import com.readingbat.common.ParameterIds.SUCCESS_ID
import com.readingbat.kotest.TestDatabase
import io.kotest.matchers.string.shouldEndWith
import io.ktor.http.encodeURLPathPart

/**
 * Tests the scripts that check a student's answers and save a like, and the one that asks a visitor to log in.
 *
 * The server's reply to the first two isn't always the results. It is a page when the challenge is gone or the login has
 * expired, and empty when there are too many requests.
 */
class PlaywrightChallengePageTest :
  LocalBrowserSpec(
    TestData.readTestContent().apply {
      java {
        group(ODD_GROUP) {
          packageName = "com.readingbat.testcontent"
          challenge(ODD_CHALLENGE) { fileName = "StringArrayTest1.java" }
        }
      }
    },
  ) {
  private val badReplies: Map<String, (Route) -> Unit> =
    mapOf(
      "a page" to { it.fulfill(Route.FulfillOptions().setContentType("text/html").setBody("<html>Not found</html>")) },
      "nothing" to { it.fulfill(Route.FulfillOptions().setStatus(429)) },
      "a lost connection" to { it.abort() },
    )

  private fun Page.checkAnswers() = getByText("Check My Answers").click()

  private fun Page.like() = locator("#$LIKE_CLEAR button").click()

  init {
    beforeSpec { TestDatabase.connectAndMigrate() }

    "Answers are checked and likes are saved, whatever characters the names have" {
      withPage(ODD_PAGE) { page ->
        page.checkAnswers()
        assertThat(page.locator("#$STATUS_ID")).containsText("0 of 3 correct.")
        assertThat(page.locator("#$SPINNER_ID")).isEmpty()

        page.like()
        assertThat(page.locator("#$LIKE_COLOR")).isVisible()
        assertThat(page.locator("#$LIKE_SPINNER_ID")).isEmpty()
      }
    }

    for ((name, reply) in badReplies) {
      "An answer check that gets $name asks the student to reload" {
        withPage(PAGE) { page ->
          page.route("**$CHECK_ANSWERS_ENDPOINT", reply)
          page.checkAnswers()
          assertThat(page.locator("#$STATUS_ID")).containsText("Reload the page")
          assertThat(page.locator("#$SPINNER_ID")).isEmpty()
          assertThat(page.locator("#$SUCCESS_ID")).isEmpty()
        }
      }

      "A like that gets $name asks the student to reload" {
        withPage(PAGE) { page ->
          page.route("**$LIKE_DISLIKE_ENDPOINT", reply)
          page.like()
          assertThat(page.locator("#$LIKE_STATUS_ID")).containsText("Reload the page")
          assertThat(page.locator("#$LIKE_SPINNER_ID")).isEmpty()
          assertThat(page.locator("#$LIKE_CLEAR")).isVisible()
        }
      }
    }

    "A like doesn't cancel an answer check that is still running" {
      val checks: MutableList<Route> = []
      withPage(PAGE) { page ->
        page.route("**$CHECK_ANSWERS_ENDPOINT") { checks += it }
        page.checkAnswers()
        page.waitForCondition { checks.isNotEmpty() }
        page.like()
        assertThat(page.locator("#$LIKE_COLOR")).isVisible()

        checks.single().resume()
        assertThat(page.locator("#$STATUS_ID")).containsText("0 of 3 correct.")
      }
    }

    "A visitor who opens a challenge is asked to log in, whatever characters the names have" {
      withPage(ODD_GROUP_PAGE) { page ->
        page.getByText(ODD_CHALLENGE).click()
        assertThat(page.locator("#oauth-modal")).isVisible()
        page.url() shouldEndWith ODD_GROUP_PAGE
      }
    }
  }

  private companion object {
    // Characters that mean something in a script or in the data that a form sends
    const val ODD_GROUP = """R&D "Basics""""
    const val ODD_CHALLENGE = "Bob's 1+1"

    const val PAGE = "$CHALLENGE_ROOT/java/$GROUP_NAME/StringArrayTest1"
    val ODD_GROUP_PAGE = "$CHALLENGE_ROOT/java/${ODD_GROUP.encodeURLPathPart()}"
    val ODD_PAGE = "$ODD_GROUP_PAGE/${ODD_CHALLENGE.encodeURLPathPart()}"
  }
}
