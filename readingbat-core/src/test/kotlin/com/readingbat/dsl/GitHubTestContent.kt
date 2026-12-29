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

package com.readingbat.dsl

import com.pambrose.common.util.GitHubRepo
import com.pambrose.common.util.OwnerType.Organization
import com.readingbat.dsl.ReturnType.BooleanArrayType
import com.readingbat.dsl.ReturnType.FloatType
import com.readingbat.dsl.ReturnType.StringArrayType
import io.kotest.matchers.nulls.shouldNotBeNull
import java.io.File

/** Content in a GitHub repo, backed by this repo's own test challenges, for tests of loading and storing it. */
internal object GitHubTestContent {
  val repo = FakeRepoReader.repoRef("readingbat-core")

  const val JAVA_DIR = "src/test/java/com/readingbat/testcontent"
  const val KOTLIN_DIR = "src/test/kotlin/com/readingbat/testcontent"
  const val PYTHON_DIR = "python/testcontent"

  /** The challenge files, by the paths they have in the fake repo. */
  val files: Map<String, String> =
    buildMap {
      [JAVA_DIR to File(JAVA_DIR), KOTLIN_DIR to File(KOTLIN_DIR), PYTHON_DIR to File("../$PYTHON_DIR")]
        .forEach { (path, dir) -> dir.listFiles().orEmpty().forEach { put("$path/${it.name}", it.readText()) } }
    }

  /** Returns these files with what [change] makes of the one at [path]. */
  fun Map<String, String>.edit(path: String, change: (String) -> String) = this + (path to change(getValue(path)))

  /** A reader whose only repo is at commit `sha1`, where it has [files]. */
  fun reader(files: Map<String, String> = this.files) = FakeRepoReader().apply { push(repo, "sha1", files) }

  fun sources(reader: RepoReader = reader()) = ContentSources(reader, pinned = true)

  fun ReadingBatContent.snapshot(coreVersion: String = "1.0") = toSnapshot(coreVersion, "hash").shouldNotBeNull()

  /** The content the DSL makes: challenges in every language, included with a prefix as readingbat-site does. */
  fun create(sources: ContentSources = sources()): ReadingBatContent =
    sources.whileCurrent {
      readingBatContent {
        val included =
          readingBatContent {
            repo = GitHubRepo(Organization, "readingbat", "readingbat-core")

            java {
              srcPath = "src/test/java"
              group("Java Tests") {
                packageName = "com.readingbat.testcontent"
                description = "Java **tests**"
                challenge("StringListTest1") { codingBatEquiv = "p123" }
                includeFiles = "StringArray*.java"
              }
            }

            kotlin {
              srcPath = "src/test/kotlin"
              group("Kotlin Tests") {
                packageName = "com.readingbat.testcontent"
                challenge("StringArrayKtTest2") {
                  description = "From the DSL"
                  returnType = StringArrayType
                }
                includeFilesWithType = "StringArrayKt*.kt" returns StringArrayType
              }
            }

            python {
              group("Python Tests") {
                packageName = "testcontent"
                challenge("boolean_array_test") { returnType = BooleanArrayType }
                challenge("float_test") { returnType = FloatType }
              }
            }
          }

        include(included.java)
        include(included.kotlin)
        include(included.python, "Athenian: ")
      }
    }
}
