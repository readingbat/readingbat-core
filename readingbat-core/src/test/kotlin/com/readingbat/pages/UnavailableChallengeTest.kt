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
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.classSummaryEndpoint
import com.readingbat.common.Endpoints.studentSummaryEndpoint
import com.readingbat.createUser
import com.readingbat.dsl.FakeRepoReader
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.dsl.GitHubTestContent.edit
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

/** Tests the pages that need a challenge's answers when it can't be evaluated and has no old version to show. */
class UnavailableChallengeTest : StringSpec() {
  private fun brokenContent() =
    FakeRepoReader()
      .apply {
        val files = GitHubTestContent.files.edit("$JAVA_DIR/$BROKEN.java") { it.replace(";", "") }
        push(GitHubTestContent.repo, "sha1", files)
      }
      .let { GitHubTestContent.create(GitHubTestContent.sources(it)) }

  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "a challenge that can't be evaluated has a page that says so, and the others work" {
      withBrowser(brokenContent(), user = null) {
        get("$CHALLENGE_ROOT/java/$GROUP/$BROKEN").bodyAsText() shouldContain UNAVAILABLE
        get("$CHALLENGE_ROOT/java/$GROUP/StringArrayTest1").bodyAsText() shouldNotContain UNAVAILABLE
      }
    }

    "a teacher's summaries work without it" {
      val teacher = createUser("teacher")
      val student = createUser("student")
      val classCode = ClassCode.newClassCode()
      teacher.addClassCode(classCode, "Class ${classCode.classCode}")
      student.enrollInClass(classCode)

      withBrowser(brokenContent(), teacher, classCode) {
        val studentPage = get(studentSummaryEndpoint(classCode, Java.languageName, student)).bodyAsText()
        studentPage shouldContain "Student Summary"
        studentPage shouldContain "StringArrayTest1-0"
        studentPage shouldNotContain "$BROKEN-0"

        val classPage = get(classSummaryEndpoint(classCode, Java.languageName, GroupName(GROUP))).bodyAsText()
        classPage shouldContain "Class Summary"
        classPage shouldContain "StringArrayTest1-0"
        classPage shouldNotContain "$BROKEN-0"
      }
    }
  }

  private companion object {
    const val BROKEN = "StringListTest1"
    const val UNAVAILABLE = "This challenge is unavailable right now."
    val GROUP = "Java Tests".encode()
  }
}
