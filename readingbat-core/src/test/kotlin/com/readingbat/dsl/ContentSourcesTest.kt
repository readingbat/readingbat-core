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

import com.pambrose.common.util.FileSource
import com.pambrose.common.util.OwnerType
import com.readingbat.dsl.FakeRepoReader.Companion.repoRef
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Tests how content reads GitHub repos: each repo at one commit, from a single download, rather than the seven API
 * calls per group that made up over a third of a production startup.
 */
class ContentSourcesTest : StringSpec() {
  private val java = repoRef("java-content")
  private val python = repoRef("python-content")

  private fun reader() =
    FakeRepoReader().apply {
      push(
        java,
        "sha1",
        mapOf(
          "src/main/java/warmup1/A.java" to "class A",
          "src/main/java/warmup1/B.java" to "class B",
          "src/main/java/warmup1/nested/C.java" to "class C",
          "src/main/kotlin/Content.kt" to "val content = 1",
        ),
      )
      push(python, "sha2", mapOf("src/main/java/warmup1/other.py" to "x"))
    }

  private fun zipOf(vararg entries: Pair<String, ByteArray>) =
    ByteArrayOutputStream().also { out ->
      ZipOutputStream(out).use { zip ->
        entries.forEach { (name, bytes) ->
          zip.putNextEntry(ZipEntry(name))
          zip.write(bytes)
          zip.closeEntry()
        }
      }
    }.toByteArray().inputStream()

  init {
    "file names are those directly in the directory, however its path is written" {
      val sources = ContentSources(reader())
      sources.fileNames(java, "src/main/java/warmup1") shouldContainExactlyInAnyOrder ["A.java", "B.java"]
      sources.fileNames(java, "./src/main/java//warmup1/") shouldContainExactlyInAnyOrder ["A.java", "B.java"]
      sources.fileNames(java, "src/main/java/missing").shouldBeEmpty()
    }

    "each repo is downloaded once and repos with the same path are kept apart" {
      val reader = reader()
      val sources = ContentSources(reader)
      repeat(3) { sources.fileNames(java, "src/main/java/warmup1") }
      sources.fileNames(python, "src/main/java/warmup1") shouldContainExactly ["other.py"]
      reader.filesCalls shouldBe 2
      reader.headCalls shouldBe 2
      sources.inputs.map { it.commit } shouldContainExactlyInAnyOrder
        [RepoCommit(java, "sha1"), RepoCommit(python, "sha2")]
    }

    "a pinned read comes from the commit's download and keeps to that commit after a push" {
      val reader = reader()
      val sources = ContentSources(reader, pinned = true)
      sources.read(java, "src/main/java/warmup1/A.java") shouldBe "class A"
      reader.push(java, "sha9", mapOf("src/main/java/warmup1/A.java" to "changed"))
      sources.read(java, "src/main/java/warmup1/A.java") shouldBe "class A"
      reader.filesRead.shouldBeEmpty()
      shouldThrow<FileNotFoundException> { sources.read(java, "missing.java") }.message shouldContain "missing.java"
    }

    "an unpinned read takes the file from the branch, without an API call" {
      val reader = reader()
      ContentSources(reader).read(java, "src/main/kotlin/Content.kt") shouldBe "val content = 1"
      reader.filesRead shouldContainExactly ["src/main/kotlin/Content.kt"]
      reader.headCalls shouldBe 0
      reader.filesCalls shouldBe 0
    }

    "sources given a commit read at it, though the branch has moved on" {
      val reader = reader()
      reader.push(java, "sha9", mapOf("src/main/java/warmup1/A.java" to "changed"))
      ContentSources(reader, [RepoCommit(java, "sha1")], pinned = true)
        .read(java, "src/main/java/warmup1/A.java") shouldBe "class A"
      reader.headCalls shouldBe 0
    }

    "inputs are the same at another commit until something that was read changes" {
      val dir = "src/main/java/warmup1"
      val files = mapOf("$dir/A.java" to "class A", "$dir/B.java" to "class B", "README.md" to "one")
      val reader = FakeRepoReader().apply { push(java, "sha1", files) }
      val sources = ContentSources(reader, pinned = true)
      sources.fileNames(java, dir)
      sources.read(java, "$dir/A.java")
      shouldThrow<FileNotFoundException> { sources.read(java, "missing.java") }
      val inputs = sources.inputs.single()
      inputs.commit shouldBe RepoCommit(java, "sha1")
      inputs.paths shouldContainExactly ["missing.java", "$dir/", "$dir/A.java"]

      fun isSameWith(changed: Map<String, String>): Boolean {
        reader.push(java, "sha2", changed)
        val newSources = ContentSources(reader, pinned = true)
        return newSources.hasSame(inputs).also { newSources.inputs.shouldBeEmpty() }
      }
      isSameWith(files) shouldBe true
      isSameWith(files + ("README.md" to "two")) shouldBe true
      isSameWith(files + ("$dir/B.java" to "changed, but never read")) shouldBe true
      isSameWith(files + ("$dir/A.java" to "changed")) shouldBe false
      isSameWith(files + ("$dir/C.java" to "new")) shouldBe false
      isSameWith(files - "$dir/A.java") shouldBe false
      isSameWith(files + ("missing.java" to "found")) shouldBe false
    }

    "a GitHubContent source reads through the repo reader and a local file doesn't" {
      val sources = ContentSources(reader(), pinned = true)
      sources.read(GitHubContent(OwnerType.Organization, "readingbat", "java-content")) shouldBe "val content = 1"
      sources.read(FileSource("../settings.gradle.kts")) shouldContain "readingbat"
    }

    "content created while sources are current shares them, and content created later doesn't" {
      val sources = ContentSources(reader())
      val content = sources.whileCurrent { ReadingBatContent() }
      (content.sources === sources) shouldBe true
      (ReadingBatContent().sources === sources) shouldBe false
    }

    "a failed include is recorded, not just logged" {
      val reader = reader().apply { failure = IOException("GitHub is down") }
      val content = ContentSources(reader, pinned = true).whileCurrent { ReadingBatContent() }
      GitHubContent(OwnerType.Organization, "readingbat", "java-content").eval(content).java.isEmpty() shouldBe true
      content.sources.failures.map { it.message } shouldContainExactly ["GitHub is down"]
    }

    "an archive's files lose its top-level directory, and directories and large files are left out" {
      val zip =
        zipOf(
          "repo-sha1/" to ByteArray(0),
          "repo-sha1/README.md" to "héllo".toByteArray(),
          "repo-sha1/src/" to ByteArray(0),
          "repo-sha1/src/A.java" to "class A".toByteArray(),
          "repo-sha1/big.jar" to ByteArray(2_000_000),
        )
      GitHubReader.unzip(zip) shouldContainExactly mapOf("README.md" to "héllo", "src/A.java" to "class A")
    }

    "a call that takes too long fails with an IOException" {
      val e =
        shouldThrow<IOException> {
          GitHubReader.timed("waiting", 50.milliseconds) { Thread.sleep(5.minutes.inWholeMilliseconds) }
        }
      e.message shouldContain "waiting"
    }
  }
}
