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
import com.readingbat.TestData
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import io.kotest.core.spec.style.StringSpec
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer

/** A spec whose tests open pages of a local server with [content] in Chromium. */
abstract class LocalBrowserSpec(content: ReadingBatContent = TestData.readTestContent()) : StringSpec() {
  private lateinit var server: EmbeddedServer<*, *>
  private lateinit var baseUrl: String
  private lateinit var playwright: Playwright
  private lateinit var browser: Browser

  init {
    beforeSpec {
      initTestProperties()
      server = embeddedServer(CIO, port = 0) { testModule(content) }.also { it.start(wait = false) }
      baseUrl = "http://localhost:${server.engine.resolvedConnectors().first().port}"
      playwright = Playwright.create()
      browser = playwright.chromium().launch(BrowserType.LaunchOptions().setHeadless(true))
    }

    afterSpec {
      browser.close()
      playwright.close()
      server.stop(1000, 5000)
    }
  }

  /** Runs [block] with the page at [path], in a browser session of its own. */
  protected fun withPage(path: String, block: (Page) -> Unit) =
    browser.newPage().use { page ->
      page.navigate(baseUrl + path)
      block(page)
    }
}
