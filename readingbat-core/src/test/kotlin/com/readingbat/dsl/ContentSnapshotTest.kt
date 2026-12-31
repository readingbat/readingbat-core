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

import com.pambrose.common.util.FileSystemSource
import com.pambrose.common.util.OwnerType.Organization
import com.pambrose.common.util.pathOf
import com.readingbat.TestData
import com.readingbat.common.Constants.CHALLENGE_NOT_FOUND
import com.readingbat.common.FunctionInfo
import com.readingbat.dsl.GitHubTestContent.snapshot
import com.readingbat.dsl.ReturnType.IntType
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.kotest.TestSupport.answerAllWith
import com.readingbat.kotest.TestSupport.answerAllWithCorrectAnswer
import com.readingbat.kotest.TestSupport.forEachGroup
import com.readingbat.kotest.TestSupport.forEachLanguage
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.kotest.TestSupport.testModule
import com.readingbat.posts.AnswerStatus.CORRECT
import com.readingbat.posts.AnswerStatus.INCORRECT
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.maps.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json

/** Tests that content restored from a stored snapshot is the content that was stored, answers included. */
class ContentSnapshotTest : StringSpec() {
  private fun ContentSnapshot.throughJson() = Json.decodeFromString<ContentSnapshot>(Json.encodeToString(this))

  private suspend fun ContentSnapshot.withAnswers(): ContentSnapshot {
    val content = toContent(GitHubTestContent.sources())
    return mapChallenges { it.copy(evaluated = content[languageType, groupName].findChallenge(it.name).evaluated()) }
  }

  private fun Challenge.definition() =
    [
      path, sourcePath, md5(), fileName, codingBatEquiv, description, declaredReturnType,
      challengeGroup.groupName, challengeGroup.packageName, challengeGroup.parsedDescription,
      challengeGroup.languageGroup.repo.toString(), challengeGroup.languageGroup.branchName,
    ].map { it.toString() }

  private fun FunctionInfo.values() =
    [
      languageName, challengeMd5, originalCode, codeSnippet, invocations.map { it.value }, returnType, correctAnswers,
      placeHolder, challenge.description, challenge.parsedDescription,
    ].map { it.toString() }

  init {
    beforeEach { initTestProperties() }

    "restored content has the same groups and challenges, in the same order" {
      val content = GitHubTestContent.create()
      val restored = content.snapshot().throughJson().toContent(GitHubTestContent.sources())
      restored.allChallenges.shouldNotBeEmpty()
      restored.allChallenges.map { it.definition() } shouldContainExactly
        content.allChallenges.map { it.definition() }
      restored.python.challengeGroups.map { it.groupName.value } shouldContainExactly ["Athenian: Python Tests"]
      restored.java["Java Tests"].challenges.map { it.challengeName.value } shouldContainExactly
        ["StringListTest1", "StringArrayTest1", "StringArrayTest2"]
    }

    "restored challenges have the same answers, without reading or running their source again" {
      val content = GitHubTestContent.create()
      val stored = content.snapshot().withAnswers().throughJson()

      val reader = GitHubTestContent.reader()
      val restored = stored.toContent(ContentSources(reader, stored.inputs.commits, pinned = true))
      restored.functionInfoMap shouldHaveSize restored.allChallenges.size
      restored.allChallenges.map { it.functionInfo().values() } shouldContainExactly
        content.allChallenges.map { it.functionInfo().values() }
      reader.filesCalls shouldBe 0
      reader.headCalls shouldBe 0
    }

    "restored answers check responses the way computed ones do" {
      val stored = GitHubTestContent.create().snapshot().withAnswers().throughJson()
      val restored = stored.toContent(GitHubTestContent.sources())
      restored.allChallenges.forEach { challenge ->
        val info = challenge.functionInfo()
        info.correctAnswers.forEachIndexed { i, answer ->
          info.checkResponse(i, answer).correct shouldBe true
          info.checkResponse(i, "wrong").correct shouldBe false
        }
      }
    }

    "restored content has the same pages as the content it came from, and accepts the same answers" {
      suspend fun ReadingBatContent.pages(): List<String> {
        val pages: MutableList<String> = []
        testApplication {
          application { testModule(this@pages) }
          forEachLanguage {
            val root = contentRoot
            pages += client.get(root).bodyAsText()
            forEachGroup {
              pages += client.get(pathOf(root, groupName)).bodyAsText()
              challenges.forEach { challenge ->
                pages += client.get(pathOf(root, groupName, challenge.challengeName)).bodyAsText()
                challenge.answerAllWithCorrectAnswer(this@testApplication) { answerStatus shouldBe CORRECT }
                challenge.answerAllWith(this@testApplication, "wrong") { answerStatus shouldBe INCORRECT }
              }
            }
          }
        }
        return pages
      }

      val content = GitHubTestContent.create()
      val restored = content.snapshot().withAnswers().throughJson().toContent(GitHubTestContent.sources())
      val pages = restored.pages()
      pages shouldHaveSize 6 + restored.allChallenges.size
      pages.none { CHALLENGE_NOT_FOUND in it } shouldBe true
      // Two parts of a page are different each time it is served: a page counter, and a link to a random challenge
      val varying = Regex("""sessionid=\d+|<a href="[^"]*">chance</a>""")
      pages.map { it.replace(varying, "") } shouldContainExactly content.pages().map { it.replace(varying, "") }
    }

    "all restored challenges share one cache, so clearing it reaches included groups" {
      val restored = GitHubTestContent.create().snapshot().withAnswers().toContent(GitHubTestContent.sources())
      restored.functionInfoMap.clear()
      restored.functionInfoMap shouldHaveSize 0
      restored.java["Java Tests"]["StringListTest1"].functionInfo().correctAnswers.shouldNotBeEmpty()
      restored.functionInfoMap shouldHaveSize 1
    }

    "a content shares one cache with the contents it includes, before it is stored too" {
      val content = GitHubTestContent.create()
      content.java["Java Tests"]["StringListTest1"].functionInfo()
      content.functionInfoMap shouldHaveSize 1
    }

    "a challenge's key changes with whatever its answers depend on, and with nothing else" {
      fun key(
        coreVersion: String = "1.0",
        source: String = "x = 1",
        type: ReturnType = IntType,
        desc: String = "",
        otherFile: String = "",
      ): String? {
        val reader =
          FakeRepoReader().apply {
            push(GitHubTestContent.repo, "sha$otherFile", mapOf("python/pkg/a.py" to source, "README.md" to otherFile))
          }
        return ContentSources(reader, pinned = true)
          .whileCurrent {
            readingBatContent {
              python {
                repo = GitHubTestContent.repo.toRepo()
                group("G") {
                  packageName = "pkg"
                  challenge("a") {
                    returnType = type
                    description = desc
                  }
                }
              }
            }
          }.snapshot(coreVersion).groups.single().challenges.single().key
      }

      key() shouldNotBe null
      key(otherFile = "changed") shouldBe key()
      [
        key(), key(coreVersion = "1.1"), key(source = "x = 2"), key(type = ReturnType.StringListType), key(desc = "d"),
      ].shouldBeUnique()
    }

    "a challenge's old version is found by its source file, and by its name if the file has moved" {
      val previous = GitHubTestContent.create().snapshot().withAnswers()
      val next = previous.mapChallenges { it.copy(evaluated = null) }
      val renamed = next.copy(groups = next.groups.map { it.copy(name = "New ${it.name}") })
      val moved = next.copy(groups = next.groups.map { it.copy(packageName = "elsewhere") })
      val expected = previous.challenges.map { it.evaluated }

      renamed.withOldVersionsFrom(previous).challenges.map { it.oldVersion } shouldContainExactly expected
      moved.withOldVersionsFrom(previous).challenges.map { it.oldVersion } shouldContainExactly expected
    }

    "a challenge whose file is missing has no key" {
      val files = GitHubTestContent.files.filterKeys { "float_test" !in it }
      GitHubTestContent.create(GitHubTestContent.sources(GitHubTestContent.reader(files))).snapshot().groups
        .flatMap { it.challenges }.single { it.name == "float_test" }.key.shouldBeNull()
    }

    "content with an include that failed can't be snapshotted" {
      val content = GitHubTestContent.create()
      GitHubContent(Organization, "readingbat", "missing").eval(content)
      shouldThrow<IllegalStateException> { content.snapshot() }
    }

    "content with a local group can't be snapshotted" {
      TestData.readTestContent().toSnapshot("1.0", "hash").shouldBeNull()
      GitHubTestContent.create()
        .apply {
          python {
            repo = FileSystemSource("../")
            group("Local") { packageName = "testcontent" }
          }
        }.toSnapshot("1.0", "hash").shouldBeNull()
    }
  }
}
