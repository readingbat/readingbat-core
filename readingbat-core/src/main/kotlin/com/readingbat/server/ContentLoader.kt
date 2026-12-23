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

package com.readingbat.server

import com.pambrose.common.util.FileSource
import com.pambrose.common.util.md5Of
import com.pambrose.common.util.runCatchingCancellable
import com.readingbat.BuildConfig
import com.readingbat.dsl.ChallengeSnapshot
import com.readingbat.dsl.ContentSnapshot
import com.readingbat.dsl.ContentSources
import com.readingbat.dsl.EvaluatedChallenge
import com.readingbat.dsl.GitHubReader
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.RepoCommit
import com.readingbat.dsl.RepoReader
import com.readingbat.dsl.agentLaunchId
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.dsl.evalContentDsl
import com.readingbat.dsl.evaluated
import com.readingbat.dsl.toSnapshot
import com.readingbat.server.ReadingBatServer.metrics
import com.readingbat.server.ServerUtils.logToShim
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeSource

/**
 * Loads the server's content, and keeps it up to date.
 *
 * With a [store], the server starts with the content and answers stored there, and builds them again only when the DSL
 * file, something the content uses in a GitHub repo, or readingbat-core has changed. Until the new content is complete, the server keeps the content it has. It also keeps it if any part of the new content fails to load,
 * since what is left would otherwise look like content that someone had deleted.
 *
 * Without a [store], or if some of the content is in local files, which have no commit to compare, the content is
 * loaded once, and again on [rebuild].
 *
 * @param coreVersion the version of readingbat-core, which has a say in every answer
 * @param checkInterval how long to wait between checks for changed content, or zero to check only at startup
 * @param serve makes content the server's. Called again each time the content changes
 */
internal class ContentLoader(
  private val dslFileName: String,
  private val variableName: String,
  private val store: ContentSnapshotStore?,
  private val reader: RepoReader = GitHubReader,
  private val coreVersion: String = BuildConfig.CORE_VERSION,
  private val checkInterval: Duration,
  private val timeSource: TimeSource = TimeSource.Monotonic,
  private val serve: (ReadingBatContent) -> Unit,
) {
  // Held while content is loaded, checked, or built, so the fields below need no other protection
  private val mutex = Mutex()
  private var content: ReadingBatContent? = null

  // What the content was restored from, or null if it wasn't
  private var snapshot: ContentSnapshot? = null
  private var lastFailure: FailedBuild? = null

  // The keys of challenges that can't be evaluated, so that they aren't tried again at every check
  private val unevaluable: MutableSet<String> = mutableSetOf()

  /** Loads the content, and then checks it for changes until cancelled. */
  suspend fun run() {
    logFailure { start() }
    while (store != null && checkInterval.isPositive()) {
      delay(checkInterval)
      logFailure { check() }
    }
  }

  // An exception that got out of run() would stop every later check, and leave a server that was still starting on
  // the loading page with nothing to say why
  private suspend fun logFailure(block: suspend () -> Unit) {
    runCatchingCancellable { block() }.onFailure { e -> logger.error(e) { "Content load failed" } }
  }

  /** Serves the stored content and then checks it for changes, or builds the content if none is stored. */
  suspend fun start() =
    mutex.withLock {
      val stored = store?.load()
      if (stored != null) {
        serve(stored, stored.toContent(ContentSources(reader, stored.commits, pinned = true)))
        logger.info { "Restored ${stored.describe()} from the DBMS" }
        checkForChanges()
      } else {
        build(newSources())
      }
    }

  /** Builds the content if it has changed. */
  suspend fun check() = mutex.withLock { checkForChanges() }

  /** Builds the content and all of its answers, changed or not, and reports the progress to the admin at [logId]. */
  suspend fun rebuild(logId: String) {
    if (mutex.isLocked)
      log("Waiting for the content to finish loading", logId)
    mutex.withLock {
      unevaluable.clear()
      build(newSources(), previous = null, logId = logId)
    }
  }

  /** Deletes the stored content, so that the next start builds it. The content being served stays. */
  fun deleteStored(): Boolean = store?.delete() ?: false

  private suspend fun checkForChanges() {
    val current = snapshot
    val served = content
    // Local files have no commit to compare, so content that has any is only loaded again on request
    if (served != null && current == null && lastFailure == null) return

    val (dslHash, heads) =
      runCatching {
        val repos = (current?.commits.orEmpty() + lastFailure?.commits.orEmpty()).map { it.repo }.distinct()
        dslHash() to repos.map { RepoCommit(it, reader.headSha(it)) }
      }.getOrElse { e ->
        logger.warn(e) { "Unable to check for changed content" }
        return
      }

    val sources = newSources(heads)
    if (current != null && served != null && current.isCurrent(dslHash, heads)) {
      val complete = evaluate(current, served)
      if (complete != current) {
        snapshot = complete
        store?.save(complete)
      }
    } else if (lastFailure?.isWorthRetrying(dslHash, heads) == false) {
      logger.info { "The content that failed to load hasn't changed" }
    } else if (current != null && current.isSameIn(sources, dslHash)) {
      logger.info { "Nothing the content uses has changed at ${heads.joinToString()}" }
      lastFailure = null
      val moved = current.movedTo(heads)
      serve(moved, moved.toContent(sources))
      store?.save(moved)
    } else {
      build(sources)
    }
  }

  private fun ContentSnapshot.isCurrent(dslHash: String, heads: List<RepoCommit>) =
    coreVersion == this@ContentLoader.coreVersion && this.dslHash == dslHash && heads.containsAll(commits)

  /** Whether a build from [sources] would give the same, as after a push that only changed a README. */
  private fun ContentSnapshot.isSameIn(sources: ContentSources, dslHash: String) =
    coreVersion == this@ContentLoader.coreVersion && this.dslHash == dslHash &&
      // This downloads the repos that have a new commit. If one can't be, the build fails on it too, and handles that.
      runCatching { inputs.all { sources.hasSame(it) } }.getOrDefault(false)

  /** Returns sources that read the repos in [heads] at those commits, and any other repo at its newest. */
  private fun newSources(heads: List<RepoCommit> = []) = ContentSources(reader, heads, pinned = store != null)

  /**
   * Builds the content from [sources]. A challenge that hasn't changed since [previous] keeps the answers it has there.
   */
  private suspend fun build(
    sources: ContentSources,
    previous: ContentSnapshot? = snapshot,
    logId: String = "",
  ) {
    log("Loading content using $variableName in $dslFileName", logId)
    val start = timeSource.markNow()
    val loaded =
      runCatching { evalContentDsl(FileSource(dslFileName), variableName, sources).apply { clearContentMap() } }

    loaded.mapCatching {
      if (store == null) null else it.toSnapshot(coreVersion, dslHash())
    }.onSuccess { built ->
      lastFailure = null
      if (built == null)
        serveUnstored(loaded.getOrThrow(), logId)
      else
        serveStored(built.withAnswersFrom(previous), sources, logId)
      log("Loaded content using $variableName in $dslFileName in ${start.elapsedNow().inWholeSeconds}s", logId)
    }.onFailure { e ->
      metrics.contentBuildFailedCount.labelValues(agentLaunchId()).inc()
      lastFailure = FailedBuild(runCatching { dslHash() }.getOrDefault(""), sources.commits, e.isTransient())
      val partial = loaded.getOrNull()
      if (content != null) {
        logger.error(e) { "Content load failed; still serving the previous content" }
      } else if (partial != null) {
        logger.error(e) { "Content load failed; serving the part that loaded" }
        serve(null, partial)
      } else {
        logger.error(e) { "Content load failed; user-facing routes will keep serving the loading page" }
      }
      logToShim("Content load failed: ${e.message} ${e.cause?.message.orEmpty()}", logId)
    }
  }

  private fun dslHash() = md5Of(FileSource(dslFileName).content)

  /** Serves content that can't be stored, and then loads its challenges, so that none is slow on its first use. */
  private suspend fun serveUnstored(loaded: ReadingBatContent, logId: String) {
    // A stored snapshot is now of content that this site no longer has
    store?.delete()
    serve(null, loaded)
    if (loaded.cacheChallenges) {
      val challenges = loaded.allChallenges
      val progress = Progress(challenges.size, logId)
      challenges.forEach { tryToEvaluate(it, progress) }
    }
  }

  private suspend fun serveStored(next: ContentSnapshot, sources: ContentSources, logId: String) {
    val nextContent = next.toContent(sources)
    val isFirst = snapshot == null

    // Nothing is being served yet, or only part of the content, so don't wait for the answers. A challenge used before
    // the loader reaches it is evaluated then. Storing the content now spares a restart from evaluating the DSL again.
    if (isFirst) {
      serve(next, nextContent)
      store?.save(next)
    }

    val complete = evaluate(next, nextContent, logId)
    if (isFirst) snapshot = complete else serve(complete, nextContent)
    store?.save(complete)
    log("Loaded ${complete.describe()}", logId)
  }

  private fun serve(served: ContentSnapshot?, newContent: ReadingBatContent) {
    serve(newContent)
    content = newContent
    snapshot = served
  }

  /** Returns [from] with the answers it lacks, by evaluating those challenges in [with], the content made from it. */
  private suspend fun evaluate(from: ContentSnapshot, with: ReadingBatContent, logId: String = ""): ContentSnapshot {
    val missing = from.challenges.count { it.isMissing() }
    if (missing == 0) return from

    val progress = Progress(missing, logId)
    return from.mapChallenges {
      if (it.isMissing()) {
        val challenge = with[languageType, groupName].findChallenge(it.name)
        it.copy(evaluated = tryToEvaluate(challenge, progress, it.key))
      } else {
        it
      }
    }
  }

  private fun ChallengeSnapshot.isMissing() = evaluated == null && key != null && key !in unevaluable

  /** Returns the answers of [challenge], or null if it can't be evaluated, which is then remembered for its [key]. */
  private suspend fun tryToEvaluate(
    challenge: Challenge,
    progress: Progress,
    key: String? = null,
  ): EvaluatedChallenge? =
    runCatchingCancellable { challenge.evaluated() }
      .onFailure { e ->
        logger.error(e) { "Unable to evaluate ${challenge.path}" }
        if (key != null && !e.isTransient()) unevaluable += key
      }
      .also { progress.next() }
      .getOrNull()

  private fun ContentSnapshot.describe() =
    "$evaluatedCount of ${challenges.size} challenges evaluated from ${commits.joinToString()}"

  private inner class Progress(val total: Int, private val logId: String) {
    private var count = 0

    fun next() {
      count++
      if (count % PROGRESS_STEP == 0 || count == total)
        log("Evaluated $count/$total challenges", logId)
    }
  }

  /** What a build that failed was made from. A script that doesn't compile won't until one of these changes. */
  private inner class FailedBuild(
    private val dslHash: String,
    val commits: List<RepoCommit>,
    private val transient: Boolean,
  ) {
    private val time = timeSource.markNow()

    fun isWorthRetrying(dslHash: String, heads: List<RepoCommit>) =
      transient || dslHash != this.dslHash || !heads.containsAll(commits) || time.elapsedNow() >= RETRY_INTERVAL
  }

  companion object {
    private val logger = KotlinLogging.logger {}
    private const val PROGRESS_STEP = 25

    // Something a build needs can come back without a new commit, so even an unchanged one is retried now and then
    internal val RETRY_INTERVAL = 1.hours

    private fun log(msg: String, logId: String) {
      logger.info { msg }
      logToShim(msg, logId)
    }

    /** Whether trying again soon might work: GitHub couldn't be reached, as opposed to not having the file. */
    private fun Throwable.isTransient(): Boolean {
      val causes = generateSequence(this) { it.cause }.toList()
      return causes.any { it is IOException } && causes.none { it is FileNotFoundException }
    }
  }
}
