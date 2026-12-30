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

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.readingbat.TestData
import com.readingbat.TestData.GROUP_NAME
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.ParameterIds.SPINNER_ID
import com.readingbat.common.ParameterIds.STATUS_ID
import com.readingbat.common.ParameterIds.SUCCESS_ID
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import io.kotest.core.spec.style.StringSpec
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer

/**
 * Tests what a student sees when the server's reply to an answer check isn't the results. The server answers with a
 * page when the challenge is gone or the login has expired, and with nothing when there are too many requests.
 */
class PlaywrightCheckAnswersTest : StringSpec() {
  private var server: EmbeddedServer<*, *>? = null
  private lateinit var baseUrl: String
  private lateinit var playwright: Playwright
  private lateinit var browser: Browser

  /** Checks the answers to a challenge, with the request handled by [reply]. */
  private fun checkAnswers(reply: (Route) -> Unit, block: (Page) -> Unit) =
    browser.newPage().use { page ->
      page.route("**$CHECK_ANSWERS_ENDPOINT") { reply(it) }
      page.navigate("$baseUrl/content/java/$GROUP_NAME/StringArrayTest1")
      page.getByText("Check My Answers").click()
      block(page)
    }

  private fun Page.shouldAskForReload() {
    assertThat(locator("#$STATUS_ID")).containsText("Reload the page")
    assertThat(locator("#$SPINNER_ID")).isEmpty()
    assertThat(locator("#$SUCCESS_ID")).isEmpty()
  }

  init {
    beforeSpec {
      initTestProperties()
      val testContent = TestData.readTestContent()
      server = embeddedServer(CIO, port = 0) { testModule(testContent) }.also { it.start(wait = false) }
      baseUrl = "http://localhost:${server!!.engine.resolvedConnectors().first().port}"
      playwright = Playwright.create()
      browser = playwright.chromium().launch(BrowserType.LaunchOptions().setHeadless(true))
    }

    afterSpec {
      browser.close()
      playwright.close()
      server?.stop(1000, 5000)
    }

    "Results are shown" {
      checkAnswers({ it.resume() }) { page ->
        assertThat(page.locator("#$STATUS_ID")).containsText("0 of 3 correct.")
        assertThat(page.locator("#$SPINNER_ID")).isEmpty()
      }
    }

    "A page instead of results asks the student to reload" {
      val html = Route.FulfillOptions().setStatus(200).setContentType("text/html").setBody("<html>Not found</html>")
      checkAnswers({ it.fulfill(html) }) { it.shouldAskForReload() }
    }

    "An empty reply asks the student to reload" {
      checkAnswers({ it.fulfill(Route.FulfillOptions().setStatus(429)) }) { it.shouldAskForReload() }
    }

    "A lost connection asks the student to reload" {
      checkAnswers({ it.abort() }) { it.shouldAskForReload() }
    }
  }
}
