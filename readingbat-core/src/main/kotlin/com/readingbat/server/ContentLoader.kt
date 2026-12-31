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
import com.readingbat.dsl.BuildInputs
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
import com.readingbat.dsl.challenge.FailedEvaluations
import com.readingbat.dsl.challenge.FailedEvaluations.Companion.RETRY_INTERVAL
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
import kotlin.time.TimeSource

/**
 * Loads the server's content, and keeps it up to date.
 *
 * With a [store], the server starts with the content and answers stored there, and builds them again only when the DSL
 * file, something the content uses in a GitHub repo, or readingbat-core has changed.
 *
 * Until new content is complete, the server keeps the content it has. It also keeps it if any part of the new content
 * fails to load, since what is left would otherwise look like content that someone had deleted. A challenge that can't
 * be evaluated doesn't stop the rest: with a [store], the server goes on serving the old version of that one.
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

  // The challenges that can't be evaluated, by their keys
  private var unevaluable = FailedEvaluations(timeSource)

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
        serve(stored, stored.toContent(newSources(stored.inputs.commits)))
        logger.info { "Restored ${stored.describe()} from the DBMS" }
        checkForChanges()
      } else {
        build(newSources())
      }
    }

  /** Builds the content if it has changed, and reports what it found to the admin at [logId]. */
  suspend fun check(logId: String = "") {
    logIfBusy(logId)
    mutex.withLock { checkForChanges(logId) }
  }

  /** Builds the content and all of its answers, changed or not, and reports the progress to the admin at [logId]. */
  suspend fun rebuild(logId: String) {
    logIfBusy(logId)
    mutex.withLock {
      unevaluable = FailedEvaluations(timeSource)
      Challenge.forgetFailures(timeSource)
      build(newSources(), previous = null, logId = logId)
    }
  }

  private fun logIfBusy(logId: String) {
    if (mutex.isLocked)
      log("Waiting for the content to finish loading", logId)
  }

  private suspend fun checkForChanges(logId: String = "") {
    // Local files have no commit to compare, so content that has any is only loaded again on request
    if (content != null && snapshot == null && lastFailure == null) {
      logToShim("This content can't be checked for changes. \"Reset ReadingBat Content\" loads it again", logId)
      return
    }

    val failed = lastFailure?.takeUnless { it.isDue() }
    val (heads, sources, unchanged) =
      runCatching {
        val dslHash = dslHash()
        // With another DSL file or version of core, what was built is out of date whatever its repos hold now, and they
        // may be gone. The failure goes first, since it is the newer of the two.
        val known =
          listOfNotNull(failed?.inputs, snapshot?.inputs)
            .filter { it.coreVersion == coreVersion && it.dslHash == dslHash }
        val heads = known.flatMap { it.commits }.map { it.repo }.distinct().map { RepoCommit(it, reader.headSha(it)) }
        val sources = newSources(heads)
        Triple(heads, sources, known.firstOrNull { it.repos.all(sources::hasSame) })
      }.getOrElse { e ->
        logger.warn(e) { "Unable to check for changed content" }
        logToShim("Unable to check for changed content: ${e.message}", logId)
        return
      }

    if (unchanged == null) {
      build(sources, logId = logId)
    } else if (failed != null && unchanged === failed.inputs) {
      log("The content that failed to load hasn't changed", logId)
      failed.inputs = unchanged.movedTo(heads)
    } else {
      lastFailure = null
      logToShim("The content hasn't changed", logId)
      keep(unchanged.movedTo(heads), sources, logId)
    }
  }

  /** Goes on serving the content, which is the same when made from [inputs], and adds any answers it lacks. */
  private suspend fun keep(inputs: BuildInputs, sources: ContentSources, logId: String) {
    val current = checkNotNull(snapshot)
    val served = checkNotNull(content)
    val moved = current.copy(inputs = inputs)
    if (moved != current)
      logger.info { "Nothing the content uses has changed at ${inputs.commits.joinToString()}" }
    served.origin = moved.origin

    // A challenge that is served in its old version already has answers, so its new one is tried in a copy
    val missing = moved.missing()
    val hasOld = moved.challenges.any { it.key in missing && it.oldVersion != null }
    val target = if (hasOld) moved.toContent(sources) else served
    val complete = evaluate(moved, target, missing, logId)
    if (hasOld && complete != moved) serve(complete, target) else snapshot = complete
    if (complete != current) store?.save(complete)
  }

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
      sources.requireComplete()
      if (store == null) null else it.toSnapshot(coreVersion, dslHash())
    }.onSuccess { built ->
      lastFailure = null
      if (built == null) {
        // A stored snapshot is now of content that this site no longer has
        store?.delete()
        serveUnstored(loaded.getOrThrow(), logId)
      } else {
        serveStored(built.withAnswersFrom(previous).withOldVersionsFrom(snapshot), sources, logId)
      }
      log("Loaded content using $variableName in $dslFileName in ${start.elapsedNow().inWholeSeconds}s", logId)
    }.onFailure { e ->
      metrics.contentBuildFailedCount.labelValues(agentLaunchId()).inc()
      val inputs = BuildInputs(coreVersion, runCatching { dslHash() }.getOrDefault(""), sources.inputs)
      lastFailure = FailedBuild(inputs, e.isTransient())
      val partial = loaded.getOrNull()
      if (content != null) {
        logger.error(e) { "Content load failed; still serving the previous content" }
      } else if (partial != null) {
        logger.error(e) { "Content load failed; serving the part that loaded" }
        // With a store, the next check tries again, and doesn't wait for the answers of a part
        if (store == null) serveUnstored(partial, logId) else serve(null, partial)
      } else {
        logger.error(e) { "Content load failed; user-facing routes will keep serving the loading page" }
      }
      logToShim("Content load failed: ${e.message} ${e.cause?.message.orEmpty()}", logId)
    }
  }

  private fun dslHash() = md5Of(FileSource(dslFileName).content)

  /** Serves content that can't be stored, and then loads its challenges, so that none is slow on its first use. */
  private suspend fun serveUnstored(loaded: ReadingBatContent, logId: String) {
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

    val complete = evaluate(next, nextContent, next.missing(), logId)
    if (isFirst) snapshot = complete else serve(complete, nextContent)
    store?.save(complete)
    log("Loaded ${complete.describe()}", logId)
  }

  private fun serve(served: ContentSnapshot?, newContent: ReadingBatContent) {
    served?.restoreOldVersions(newContent)
    serve(newContent)
    content = newContent
    snapshot = served
  }

  /** The keys of the challenges that have no answers and are due to be evaluated. */
  private fun ContentSnapshot.missing(): Set<String> =
    challenges.filter { it.evaluated == null }.mapNotNull { it.key }.filter { it !in unevaluable }.toSet()

  /**
   * Returns [from] with the answers of the challenges whose keys are in [missing], by evaluating them in [with], the
   * content made from it. Others can become due meanwhile, but [with] may have their old versions, so they have to wait.
   */
  private suspend fun evaluate(
    from: ContentSnapshot,
    with: ReadingBatContent,
    missing: Set<String>,
    logId: String,
  ): ContentSnapshot {
    if (missing.isEmpty()) return from

    val progress = Progress(from.challenges.count { it.key in missing }, logId)
    return from.mapChallenges {
      if (it.key in missing) {
        val challenge = with[languageType, groupName].findChallenge(it.name)
        val evaluated = tryToEvaluate(challenge, progress, it.key)
        if (evaluated == null) it else it.copy(evaluated = evaluated, oldVersion = null)
      } else {
        it
      }
    }
  }

  /** Returns the answers of [challenge], or null if it can't be evaluated, which is then remembered for its [key]. */
  private suspend fun tryToEvaluate(
    challenge: Challenge,
    progress: Progress,
    key: String? = null,
  ): EvaluatedChallenge? =
    runCatchingCancellable { challenge.evaluated() }
      .onFailure { e ->
        logger.error(e) { "Unable to evaluate ${challenge.path}" }
        logToShim("Unable to evaluate ${challenge.path}: ${e.message}", progress.logId)
        metrics.challengeEvaluationFailedCount.labelValues(agentLaunchId()).inc()
        if (key != null && !e.isTransient()) unevaluable.add(key, e)
      }
      .also { progress.next() }
      .getOrNull()

  private fun ContentSnapshot.describe(): String {
    val old = challenges.count { it.oldVersion != null }
    return "$evaluatedCount of ${challenges.size} challenges evaluated from ${inputs.commits.joinToString()}" +
      if (old > 0) ", and $old kept in an old version" else ""
  }

  private inner class Progress(val total: Int, val logId: String) {
    private var count = 0

    fun next() {
      count++
      if (count % PROGRESS_STEP == 0 || count == total)
        log("Evaluated $count/$total challenges", logId)
    }
  }

  /**
   * A build that failed. A script that doesn't compile won't until one of its [inputs] changes, but something a build
   * needs can come back without a new commit, so even an unchanged one is retried now and then.
   */
  private inner class FailedBuild(var inputs: BuildInputs, private val transient: Boolean) {
    private val time = timeSource.markNow()

    fun isDue() = transient || time.elapsedNow() >= RETRY_INTERVAL
  }

  companion object {
    private val logger = KotlinLogging.logger {}
    private const val PROGRESS_STEP = 25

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
