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
import com.pambrose.common.util.OwnerType
import com.pambrose.common.util.pathOf
import com.readingbat.server.ReadingBatServer.metrics
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import org.kohsuke.github.GHFileNotFoundException
import org.kohsuke.github.GHRepository
import org.kohsuke.github.GitHub
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.measureTimedValue

/** A branch, or a tag, of a GitHub repo that content is read from. */
@Serializable
internal data class RepoRef(
  val ownerType: OwnerType,
  val ownerName: String,
  val repoName: String,
  val branchName: String,
  val scheme: String = "https://",
  val domainName: String = "github.com",
) {
  constructor(repo: GitHubRepo, branchName: String) :
    this(repo.ownerType, repo.ownerName, repo.repoName, branchName, repo.scheme, repo.domainName)

  val fullName get() = "$ownerName/$repoName"

  fun toRepo() = GitHubRepo(ownerType, ownerName, repoName, scheme, domainName)

  override fun toString() = "$fullName@$branchName"
}

/** The commit [sha] of [repo]. */
@Serializable
internal data class RepoCommit(val repo: RepoRef, val sha: String) {
  override fun toString() = "$repo (${sha.take(8)})"
}

/** Reads GitHub repos. Every method blocks, and throws an [IOException] if GitHub can't be reached. */
internal interface RepoReader {
  /** Returns the SHA of the commit that [repo]'s branch or tag is at. */
  fun headSha(repo: RepoRef): String

  /** Returns the text of each file in [commit], by its path from the root of the repo. */
  fun files(commit: RepoCommit): Map<String, String>

  /** Returns the text of the file at [path] in [repo]'s branch or tag, without the GitHub API. */
  fun file(repo: RepoRef, path: String): String
}

/**
 * Reads repos from GitHub, with the credentials that `GITHUB_OAUTH` or `~/.github` give. Without any it reads them
 * anonymously, which GitHub allows for 60 calls an hour from one address.
 */
internal object GitHubReader : RepoReader {
  private val logger = KotlinLogging.logger {}
  private val github by lazy {
    runCatching { GitHub.connect() }
      .getOrElse { e ->
        logger.warn { "Reading GitHub repos anonymously, at 60 calls an hour: ${e.message}" }
        GitHub.connectAnonymously()
      }
  }

  // Getting a repo is an API call of its own
  private val repos = ConcurrentHashMap<String, GHRepository>()

  // github-api sets no timeout of its own, and the content loader makes these calls one at a time, so a call that
  // hung would stop every later check for new content.
  private val CALL_TIMEOUT = 1.minutes

  // Far above any challenge or DSL file. It keeps jars and images out of memory.
  private const val MAX_FILE_BYTES = 1_000_000

  private fun find(repo: RepoRef) = repos.computeIfAbsent(repo.fullName) { github.getRepository(it) }

  override fun headSha(repo: RepoRef): String =
    timed("Reading the head of $repo") {
      try {
        find(repo).getRef("heads/${repo.branchName}").`object`.sha
      } catch (e: GHFileNotFoundException) {
        // Not a branch: branchName can also name a tag. A GHRepository remembers the commit it found for a name, so a
        // tag that has moved needs a new one.
        github.getRepository(repo.fullName).getCommit(repo.branchName).shA1
      }
    }

  /** Downloads [commit]'s archive: one API call, however many files the repo has. */
  override fun files(commit: RepoCommit): Map<String, String> {
    val timer = metrics.githubDirectoryReadDuration.labelValues(agentLaunchId()).startTimer()
    try {
      val (files, dur) =
        measureTimedValue {
          timed("Downloading $commit") {
            find(commit.repo).readZip({ unzip(it) }, commit.sha)
          }
        }
      logger.info { "Downloaded ${files.size} files of $commit in $dur" }
      return files
    } finally {
      timer.observeDuration()
    }
  }

  override fun file(repo: RepoRef, path: String) = repo.toRepo().file(pathOf(repo.branchName, path)).content

  /** Returns the text of the files in a GitHub archive, whose entries are all in one top-level directory. */
  internal fun unzip(archive: InputStream): Map<String, String> =
    ZipInputStream(archive).use { zip ->
      buildMap {
        generateSequence { zip.nextEntry }
          .filterNot { it.isDirectory }
          .forEach { entry ->
            val bytes = zip.readNBytes(MAX_FILE_BYTES + 1)
            if (bytes.size <= MAX_FILE_BYTES)
              put(entry.name.substringAfter("/"), bytes.decodeToString())
          }
      }
    }

  /** Runs [block], interrupting it and throwing an [IOException] if it takes longer than [timeout]. */
  internal fun <T : Any> timed(description: String, timeout: Duration = CALL_TIMEOUT, block: () -> T): T =
    runBlocking {
      withTimeoutOrNull(timeout) { runInterruptible(Dispatchers.IO) { block() } }
    } ?: throw IOException("$description did not finish within $timeout")
}
