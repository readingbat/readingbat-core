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

import com.readingbat.common.ClassCode
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.TEACHER_PREFS_ENDPOINT
import com.readingbat.createUser
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.dsl.readingBatContent
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.withBrowser
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLPathPart

/**
 * Tests the prompts that ask before something is deleted. Each is an inline script with a name in it, and an apostrophe
 * that ended its string early would keep the browser from running it, so the form would be sent without asking.
 */
class ConfirmPromptTest : StringSpec() {
  private val content =
    GitHubTestContent.sources().whileCurrent {
      readingBatContent {
        repo = GitHubTestContent.repo.toRepo()
        java {
          srcPath = "src/test/java"
          group("Bob's Group") {
            packageName = JAVA_DIR.removePrefix("src/test/java/")
            challenge("Bob's Challenge") { fileName = "StringListTest1.java" }
          }
        }
      }
    }

  private val group = "$CHALLENGE_ROOT/java/${"Bob's Group".encodeURLPathPart()}"

  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "the prompt to delete a class allows an apostrophe in its description" {
      val teacher = createUser("teacher")
      val classCode = ClassCode.newClassCode()
      teacher.addClassCode(classCode, "Ms. Smith's class $classCode")
      withBrowser(content, teacher) {
        get(TEACHER_PREFS_ENDPOINT).bodyAsText() shouldContain
          """return confirm('Are you sure you want to delete class \&quot;Ms. Smith\'s class $classCode\&quot; [$classCode]?')"""
      }
    }

    "the prompt to clear a group's answers allows an apostrophe in its name" {
      withBrowser(content, createUser("student")) {
        get(group).bodyAsText() shouldContain """previous answers for group \&quot;Bob\'s Group\&quot;?')"""
      }
    }

    "the prompt to clear a challenge's answers allows an apostrophe in its name" {
      withBrowser(content, createUser("student")) {
        get("$group/${"Bob's Challenge".encodeURLPathPart()}").bodyAsText() shouldContain
          """previous answers for \&quot;Bob\'s Challenge\&quot;?')"""
      }
    }
  }
}
