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

import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.toSnapshot
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.pages.AdminPage.contentStatusRows
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RESET_CACHE
import com.readingbat.server.ws.PubSubCommandsWs.AdminCommand.RESET_CONTENT_DSL
import com.readingbat.server.ws.PubSubCommandsWs.publishAdminCommand
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.html.stream.createHTML
import kotlinx.html.table
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds

/** Tests the admin commands that act on content, and what the admin pages say about it. */
class ContentAdminTest : StringSpec() {
  init {
    beforeEach { initTestProperties() }

    "a content reset runs once, and other commands don't wait for it" {
      var content = GitHubTestContent.create()
      val resets = CopyOnWriteArrayList<String>()
      val finish = CompletableDeferred<Unit>()
      LoggingWs.initThreads({ content }) { logId ->
        resets += logId
        finish.await()
      }
      eventually(10.seconds) { LoggingWs.adminCommandFlow.subscriptionCount.value shouldBeGreaterThan 0 }

      try {
        publishAdminCommand(RESET_CONTENT_DSL, "log1")
        eventually(10.seconds) { resets shouldContainExactly ["log1"] }

        content.java["Java Tests"]["StringListTest1"].functionInfo()
        content.functionInfoMap.size shouldBe 1
        publishAdminCommand(RESET_CACHE, "log1")
        eventually(10.seconds) { content.functionInfoMap.size shouldBe 0 }
        resets shouldContainExactly ["log1"]

        // Clearing the answers of stored content would only slow down its challenges
        content = content.toSnapshot("1.0", "hash").shouldNotBeNull().toContent(GitHubTestContent.sources())
        content.java["Java Tests"]["StringListTest1"].functionInfo()
        val messages = CopyOnWriteArrayList<String>()
        val collector = launch { LoggingWs.logWsReadFlow.collect { if (it.logId == "log2") messages += it.text } }
        eventually(10.seconds) { LoggingWs.logWsReadFlow.subscriptionCount.value shouldBeGreaterThan 1 }
        publishAdminCommand(RESET_CACHE, "log2")
        // Other tests in this JVM may have started command processors of their own, which answer too
        eventually(10.seconds) { messages.any { "Reset ReadingBat Content" in it } shouldBe true }
        collector.cancel()
        content.functionInfoMap.size shouldBe 1
      } finally {
        finish.complete(Unit)
      }
    }

    "the admin pages count the content's challenges, and say what it was built from or that it isn't stored" {
      fun ReadingBatContent.rows() = createHTML().table { contentStatusRows(this@rows) }

      val sources = GitHubTestContent.sources()
      val content = GitHubTestContent.create(sources)
      content.rows() shouldContain "<td>Challenges:</td>"
      content.rows() shouldContain "<td>7</td>"
      content.rows() shouldContain "Not stored in the DBMS"

      val snapshot = content.toSnapshot("1.0", "hash").shouldNotBeNull()
      val restored = snapshot.toContent(sources).rows()
      restored shouldContain "<td>7</td>"
      restored shouldContain "<td>${snapshot.built}</td>"
      restored shouldContain "<td>sha1</td>"
    }
  }
}
