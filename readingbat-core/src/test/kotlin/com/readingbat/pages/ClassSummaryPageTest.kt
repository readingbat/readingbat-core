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

import com.readingbat.TestData
import com.readingbat.common.ClassCode
import com.readingbat.common.Endpoints.classSummaryEndpoint
import com.readingbat.createUser
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.server.GroupName
import com.readingbat.withBrowser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter

/**
 * Tests that a link to a teacher's class summary can't add script to the page. The group name in the link goes into the
 * page's own script, and the page is opened with the login of the teacher who follows the link.
 */
class ClassSummaryPageTest : StringSpec() {
  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "a class summary puts only the names of real groups in its script" {
      withSummary(isActive = true) { page ->
        page(TestData.GROUP_NAME) shouldContain LIVE_UPDATES

        val badPage = page("x'); alert(1); ('")
        badPage shouldContain "Class Summary"
        badPage shouldNotContain "alert(1)"
        badPage shouldNotContain LIVE_UPDATES
      }
    }

    "a class summary asks for live updates only for the active class, since no other shows the answers" {
      withSummary(isActive = false) { page ->
        val summary = page(TestData.GROUP_NAME)
        summary shouldContain "Class Summary"
        summary shouldNotContain LIVE_UPDATES
      }
    }
  }

  /** Runs [block] with what gets a teacher's summary of a class with a student in it, for the group of a given name. */
  private fun withSummary(isActive: Boolean, block: suspend (suspend (String) -> String) -> Unit) {
    val teacher = createUser("teacher")
    val classCode = ClassCode.newClassCode()
    teacher.addClassCode(classCode, "Class ${classCode.classCode}")
    createUser("student").enrollInClass(classCode)

    withBrowser(TestData.readTestContent(), teacher, classCode.takeIf { isActive }) {
      block { name ->
        val groupName = GroupName(name.encodeURLParameter())
        get(classSummaryEndpoint(classCode, Java.languageName, groupName)).bodyAsText()
      }
    }
  }

  private companion object {
    const val LIVE_UPDATES = "new WebSocket("
  }
}
