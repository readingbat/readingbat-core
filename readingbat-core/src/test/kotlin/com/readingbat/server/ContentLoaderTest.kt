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

import com.readingbat.dsl.ContentSnapshot
import com.readingbat.dsl.ContentSources
import com.readingbat.dsl.FakeRepoReader
import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.GitHubTestContent.JAVA_DIR
import com.readingbat.dsl.GitHubTestContent.KOTLIN_DIR
import com.readingbat.dsl.GitHubTestContent.PYTHON_DIR
import com.readingbat.dsl.GitHubTestContent.edit
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.ReturnType.BooleanType
import com.readingbat.dsl.agentLaunchId
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.dsl.challenge.FailedEvaluations.Companion.RETRY_INTERVAL
import com.readingbat.dsl.readingBatContent
import com.readingbat.kotest.TestSupport.initTestProperties
import com.readingbat.server.ReadingBatServer.metrics
import com.readingbat.server.ws.LoggingWs.logWsReadFlow
import com.readingbat.server.ws.PubSubCommandsWs.publishLog
import io.kotest.assertions.nondeterministic.eventually
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.core.spec.style.StringSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.CoroutineStart.UNDISPATCHED
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlin.time.measureTime

/**
 * Tests when content is built, and what is served meanwhile. The DSL runs in the real script engine, from a site's own
 * file that includes a `Content.kt` from another repo, as readingbat-site does. Only GitHub is replaced.
 *
 * To tell stored answers from computed ones, some tests store [STORED] as every answer: one that is still served was
 * not evaluated again.
 */
class ContentLoaderTest : StringSpec() {
  private val siteFile = File(tempdir(), "Content.kt")
  private val included = FakeRepoReader.repoRef("java-content")
  private val site = GitHubTestContent.repo

  private class FakeStore(var stored: ContentSnapshot? = null) : ContentSnapshotStore {
    val saved: MutableList<ContentSnapshot> = []

    override fun load() = stored

    override fun save(snapshot: ContentSnapshot) {
      stored = snapshot
      saved += snapshot
    }

    override fun delete() = (stored != null).also { stored = null }
  }

  private inner class Server(
    val store: FakeStore = FakeStore(),
    isCaching: Boolean = true,
    coreVersion: String = "1.0",
    checkInterval: Duration = Duration.ZERO,
  ) {
    val served: MutableList<ReadingBatContent> = []
    val reader: FakeRepoReader = reader()
    val time = TestTimeSource()
    val loader =
      ContentLoader(
        siteFile.path,
        "content",
        store.takeIf { isCaching },
        reader,
        coreVersion,
        checkInterval,
        time,
      ) { served += it }
  }

  /** How long the newest content takes to say that the challenge that never ends has no answers. */
  private suspend fun Server.timeToFail() =
    served.last().kotlin["Kotlin Tests"]["InfiniteLoop"]
      .let { challenge -> measureTime { shouldThrowAny { challenge.functionInfo() } } }

  /** Pushes a change to the included repo's challenge that doesn't compile. */
  private fun Server.breakJavaChallenge() =
    reader.push(included, "java2", javaFiles().edit(JAVA_FILE) { it.replace(";", "") })

  private fun ReadingBatContent.oldVersions() = allChallenges.filter { it.isOldVersion }.map { it.challengeName.value }

  /** Runs [block] with [limit] as the time that a challenge's script may take. */
  private suspend fun withScriptTimeout(limit: Duration, block: suspend () -> Unit) {
    val previous = ScriptPools.scriptTimeout
    ScriptPools.scriptTimeout = limit
    try {
      block()
    } finally {
      ScriptPools.scriptTimeout = previous
    }
  }

  /** Pushes a version of the included repo's challenge that runs what [whenRun] was given. */
  private fun Server.pushHookedJavaChallenge() =
    reader.push(
      included,
      "java2",
      javaFiles().edit(JAVA_FILE) {
        it.replace("retval.add(s1);", "((Runnable) System.getProperties().get(\"$HOOK\")).run(); retval.add(s1);")
      },
    )

  /** As [pushHookedJavaChallenge], for the site's own Kotlin challenge. */
  private fun Server.pushHookedKotlinChallenge() =
    reader.push(
      site,
      "site2",
      GitHubTestContent.files.edit(KOTLIN_FILE) {
        it.replace("arrayOf(s1, s2)", "arrayOf(s1, s2).also { (System.getProperties()[\"$HOOK\"] as Runnable).run() }")
      },
    )

  /**
   * Makes the hooked challenges run [hook]. It can fail for a reason that isn't in their source, as when the server is
   * short of memory, or let time pass. A property is all that a script can see of this test.
   */
  private fun whenRun(hook: () -> Unit) {
    System.getProperties()[HOOK] = Runnable { hook() }
  }

  private fun loopingContent() =
    readingBatContent {
      repo = site.toRepo()
      kotlin {
        srcPath = "src/test/kotlin"
        group("Kotlin Tests") {
          packageName = "com.readingbat.testcontent"
          challenge("InfiniteLoop") { returnType = BooleanType }
        }
      }
    }

  private fun reader() =
    FakeRepoReader().apply {
      push(site, "site1", GitHubTestContent.files)
      push(included, "java1", javaFiles())
    }

  private fun javaFiles(content: String = INCLUDED_DSL) =
    GitHubTestContent.files.filterKeys { it.startsWith(JAVA_DIR) } + ("src/main/kotlin/Content.kt" to content)

  private fun ReadingBatContent.names() = allChallenges.map { it.challengeName.value }

  /** The names of the challenges whose answers were computed rather than stored. */
  private suspend fun ReadingBatContent.computed() =
    allChallenges.filter { STORED !in it.functionInfo().correctAnswers }.map { it.challengeName.value }

  private var storedOnce: ContentSnapshot? = null

  /** What a server that ran before this one stored, with [STORED] for every answer. Built once, since it takes seconds. */
  private suspend fun storedContent() =
    storedOnce ?: Server().run {
      loader.start()
      store.stored.shouldNotBeNull().withStoredAnswers().also { storedOnce = it }
    }

  private fun ContentSnapshot.withStoredAnswers() =
    mapChallenges { c -> c.copy(evaluated = c.evaluated?.copy(answers = c.evaluated.answers.map { STORED })) }

  /** Runs [block] with a log id, and returns what an admin's page with that id was told, without the times. */
  private suspend fun adminLog(block: suspend (String) -> Unit): List<String> =
    coroutineScope {
      val messages =
        async(start = UNDISPATCHED) {
          logWsReadFlow
            .filter { it.logId == LOG_ID }
            .map { it.text.substringAfter("] - ") }
            .takeWhile { it != END }
            .toList()
        }
      block(LOG_ID)
      publishLog(END, LOG_ID)
      messages.await()
    }

  init {
    afterSpec { System.getProperties().remove(HOOK) }

    beforeEach {
      initTestProperties()
      Challenge.forgetFailures()
      siteFile.writeText(SITE_DSL)
    }

    "a first start serves the content before evaluating its challenges, and stores both steps" {
      with(Server()) {
        loader.start()
        served shouldHaveSize 1
        served.single().names() shouldContainExactly ALL
        served.single().functionInfoMap.size shouldBe ALL.size
        store.saved.map { it.evaluatedCount } shouldContainExactly [0, ALL.size]
        served.single().origin?.built shouldBe store.stored?.built
        reader.filesCalls shouldBe 2
      }
    }

    "a restart serves what is stored without running the DSL or reading a repo" {
      val stored = storedContent()
      with(Server(store = FakeStore(stored))) {
        loader.start()
        served shouldHaveSize 1
        served.single().names() shouldContainExactly ALL
        served.single().computed().shouldBeEmpty()
        reader.filesCalls shouldBe 0
        reader.filesRead.shouldBeEmpty()
        store.saved.shouldBeEmpty()
      }
    }

    "a push reaches the content being served, and only the changed challenge is evaluated" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        reader.push(site, "site2", GitHubTestContent.files.edit(PYTHON_FILE) { "$it\n# changed\n" })
        loader.check()
        served shouldHaveSize 2
        served.last().computed() shouldContainExactly ["float_test"]
        store.stored?.inputs?.commits.orEmpty().map { it.sha } shouldContainExactly ["java1", "site2"]
        store.saved shouldHaveSize 1

        loader.check()
        served shouldHaveSize 2
      }
    }

    "a push to an included repo's DSL changes the content" {
      with(Server(store = FakeStore(storedContent()))) {
        reader.push(included, "java2", javaFiles(INCLUDED_DSL.replace("StringListTest1", "StringListTest2")))
        loader.start()
        served.map { it.java["Java Tests"].challenges.single().challengeName.value } shouldContainExactly
          ["StringListTest1", "StringListTest2"]
        served.last().computed() shouldContainExactly ["StringListTest2"]
      }
    }

    "a change to the site's own DSL file changes the content" {
      with(Server(store = FakeStore(storedContent()))) {
        siteFile.writeText(SITE_DSL.replace("Python Tests", "Renamed"))
        loader.start()
        served.last().python.challengeGroups.single().groupName.value shouldBe "Renamed"
        served.last().computed().shouldBeEmpty()
      }
    }

    "a push that changes no file the content uses doesn't build it again" {
      val stored = storedContent()
      with(Server(store = FakeStore(stored))) {
        loader.start()
        reader.push(included, "java2", javaFiles() + ("README.md" to "changed"))
        loader.check()
        reader.filesCalls shouldBe 1
        served.last().origin?.built shouldBe stored.built
        served.last().origin?.commits.orEmpty().map { it.sha } shouldContainExactly ["java2", "site1"]
        served.last().names() shouldContainExactly ALL
        served.last().computed().shouldBeEmpty()
        store.saved.single() shouldBe store.stored

        loader.check()
        reader.filesCalls shouldBe 1
        store.saved shouldHaveSize 1
      }
    }

    "a push that adds a file an include pattern covers builds the content again" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        val source = GitHubTestContent.files.getValue("$PYTHON_DIR/boolean_array_test.py")
        reader.push(site, "site2", GitHubTestContent.files + ("$PYTHON_DIR/boolean_array_test_b.py" to source))
        loader.check()
        served.last().names() shouldContainExactlyInAnyOrder ALL + "boolean_array_test_b"
        served.last().computed() shouldContainExactly ["boolean_array_test_b"]
      }
    }

    "a new commit that can't be downloaded doesn't build the content, and the next check catches up" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        reader.push(site, "site2", GitHubTestContent.files + ("README.md" to "changed"))
        reader.downloadFailure = IOException("GitHub is down")
        loader.check()
        reader.filesCalls shouldBe 1

        reader.downloadFailure = null
        loader.check()
        reader.filesCalls shouldBe 2
        store.stored?.inputs?.commits.orEmpty().map { it.sha } shouldContainExactly ["java1", "site2"]
      }
    }

    "a repo that the content no longer uses isn't checked any more, even if it is gone" {
      with(Server(store = FakeStore(storedContent()))) {
        reader.delete(included)
        siteFile.writeText(SITE_DSL.lines().filterNot { "GitHubContent" in it }.joinToString("\n"))
        loader.start()
        served.last().names() shouldContainExactly ALL - "StringListTest1"
        store.stored?.inputs?.commits.orEmpty().map { it.repo } shouldContainExactly [site]
      }
    }

    "a new version of core serves the stored answers until it has computed its own" {
      with(Server(store = FakeStore(storedContent()), coreVersion = "2.0")) {
        loader.start()
        served shouldHaveSize 2
        served.first().computed().shouldBeEmpty()
        served.last().computed() shouldContainExactly ALL
        store.stored?.inputs?.coreVersion shouldBe "2.0"
      }
    }

    "content that doesn't compile is retried hourly or when it changes, and undoing it needs no build" {
      val stored = storedContent()
      with(Server(store = FakeStore(stored))) {
        loader.start()
        reader.push(included, "java2", javaFiles("this is not Kotlin"))
        loader.check()
        // Each build downloads both repos
        reader.filesCalls shouldBe 2
        loader.check()
        reader.filesCalls shouldBe 2

        time += RETRY_INTERVAL
        loader.check()
        reader.filesCalls shouldBe 4

        // Only java3 is downloaded, to see that what doesn't compile is still there
        reader.push(included, "java3", javaFiles("this is not Kotlin") + ("README.md" to "changed"))
        repeat(2) { loader.check() }
        reader.filesCalls shouldBe 5
        store.saved.shouldBeEmpty()

        reader.push(included, "java4", javaFiles())
        loader.check()
        reader.filesCalls shouldBe 6
        served.single().names() shouldContainExactly ALL
        served.single().origin?.built shouldBe stored.built
        store.stored?.inputs?.commits.orEmpty().map { it.sha } shouldContainExactly ["java4", "site1"]
      }
    }

    "a restart while GitHub is down serves what is stored, and later checks catch up" {
      with(Server(store = FakeStore(storedContent()))) {
        reader.failure = IOException("GitHub is down")
        loader.start()
        loader.check()
        served shouldHaveSize 1
        served.single().names() shouldContainExactly ALL

        reader.failure = null
        reader.push(site, "site2", GitHubTestContent.files)
        loader.check()
        served.last().origin?.commits.orEmpty().map { it.sha } shouldContainExactly ["java1", "site2"]
      }
    }

    "a first start while GitHub is down stores nothing, and the next check loads the content" {
      with(Server()) {
        reader.failure = IOException("GitHub is down")
        loader.start()
        store.saved.shouldBeEmpty()

        reader.failure = null
        loader.check()
        served.last().names() shouldContainExactly ALL
        store.stored?.evaluatedCount shouldBe ALL.size
      }
    }

    "a first start with an include that fails serves the rest, and then all of it as soon as it loads" {
      with(Server()) {
        reader.push(included, "java2", javaFiles("this is not Kotlin"))
        loader.start()
        served.single().names() shouldContainExactly ALL - "StringListTest1"
        store.saved.shouldBeEmpty()

        reader.push(included, "java3", javaFiles())
        loader.check()
        served shouldHaveSize 2
        served.last().names() shouldContainExactly ALL
        // Saved, and so served, before the challenges are evaluated: until then the site is missing content
        store.saved.map { it.evaluatedCount } shouldContainExactly [0, ALL.size]
      }
    }

    "a rebuild evaluates everything again, though nothing has changed" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        loader.rebuild("")
        served shouldHaveSize 2
        served.last().computed() shouldContainExactly ALL
        store.stored?.challenges.orEmpty().none { STORED in it.evaluated?.answers.orEmpty() } shouldBe true
      }
    }

    "a restart evaluates the challenges that the last run didn't get to, whatever was pushed since" {
      val partial = storedContent().mapChallenges { if (it.name == "float_test") it.copy(evaluated = null) else it }
      with(Server(store = FakeStore(partial))) {
        reader.push(included, "java2", javaFiles() + ("README.md" to "changed"))
        loader.start()
        served shouldHaveSize 1
        store.stored?.evaluatedCount shouldBe ALL.size
        served.single().computed() shouldContainExactly ["float_test"]
      }
    }

    "a challenge that never ends is given up on, and the rest of the content still loads" {
      withScriptTimeout(5.seconds) {
        siteFile.writeText(
          SITE_DSL.replace("StringArrayKtTest1", "InfiniteLoop").replace("StringArrayType", "BooleanType"),
        )
        with(Server()) {
          Challenge.forgetFailures(time)
          loader.start()
          store.stored?.challenges.orEmpty().filter { it.evaluated == null }.map { it.name } shouldContainExactly
            ["InfiniteLoop"]
          val saves = store.saved.size
          // Unlike other failures, this one isn't tried again later
          time += RETRY_INTERVAL
          measureTime { loader.check() } shouldBeLessThan ScriptPools.scriptTimeout
          store.saved shouldHaveSize saves

          // Running it again would take the whole limit, and leave another thread in the loop
          timeToFail() shouldBeLessThan ScriptPools.scriptTimeout
          reader.push(included, "java2", javaFiles(INCLUDED_DSL.replace("Java Tests", "New Name")))
          val calls = served.size
          loader.check()
          served shouldHaveSize calls + 1
          timeToFail() shouldBeLessThan ScriptPools.scriptTimeout

          // The limit can also be reached by a slow server, so a rebuild tries again
          measureTime { loader.rebuild(LOG_ID) } shouldBeGreaterThanOrEqualTo ScriptPools.scriptTimeout
        }
      }
    }

    "visitors who open a challenge that never ends at the same time run it once" {
      withScriptTimeout(3.seconds) {
        val content = GitHubTestContent.sources().whileCurrent { loopingContent() }
        val visits = ScriptPools.kotlinScriptPool.size * 2
        // With a script for each visit, half of them would have to wait for the pool
        val challenge = content.allChallenges.single()
        measureTime {
          coroutineScope {
            repeat(visits) {
              launch { shouldThrowAny { challenge.functionInfo() } }
            }
          }
        } shouldBeLessThan ScriptPools.scriptTimeout * 2
      }
    }

    "a reset lets a challenge run again, even if it was running at the time and then failed" {
      withScriptTimeout(3.seconds) {
        val challenge = GitHubTestContent.sources().whileCurrent { loopingContent() }.allChallenges.single()
        coroutineScope {
          val visit = launch { shouldThrowAny { challenge.functionInfo() } }
          delay(1.seconds)
          Challenge.forgetFailures()
          visit.join()
        }
        measureTime { shouldThrowAny { challenge.functionInfo() } } shouldBeGreaterThanOrEqualTo
          ScriptPools.scriptTimeout
      }
    }

    "a challenge that can't be evaluated is counted, and isn't run again" {
      val counter = metrics.challengeEvaluationFailedCount.labelValues(agentLaunchId())
      with(Server()) {
        breakJavaChallenge()
        val before = counter.get()
        loader.start()
        store.stored?.challenges.orEmpty().filter { it.evaluated == null }.map { it.name } shouldContainExactly
          ["StringListTest1"]
        counter.get() shouldBe before + 1

        val broken = served.last().java["Java Tests"]["StringListTest1"]
        shouldThrowAny { broken.functionInfo() }.message.orEmpty() shouldContain "isn't run again"
      }
    }

    "a challenge with the wrong return type isn't run again until the DSL is fixed" {
      siteFile.writeText(SITE_DSL.replace("StringArrayType", "IntArrayType"))
      with(Server()) {
        loader.start()
        val broken = served.last().kotlin["Kotlin Tests"]["StringArrayKtTest1"]
        shouldThrowAny { broken.functionInfo() }.message.orEmpty() shouldContain "isn't run again"

        siteFile.writeText(SITE_DSL)
        loader.check()
        store.stored?.evaluatedCount shouldBe ALL.size
      }
    }

    "a push that breaks a challenge keeps its old version until it is fixed, and serves the rest" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        breakJavaChallenge()
        reader.push(site, "site2", GitHubTestContent.files.edit(PYTHON_FILE) { "$it\n# changed\n" })
        loader.check()

        served.last().computed() shouldContainExactly ["float_test"]
        served.last().oldVersions() shouldContainExactly ["StringListTest1"]
        served.last().allChallenges.single { it.isOldVersion }.functionInfo().originalCode shouldBe
          GitHubTestContent.files.getValue(JAVA_FILE)

        reader.push(included, "java3", javaFiles().edit(JAVA_FILE) { "$it\n// fixed\n" })
        loader.check()
        served.last().computed() shouldContainExactlyInAnyOrder ["float_test", "StringListTest1"]
        served.last().oldVersions().shouldBeEmpty()
        store.stored?.challenges.orEmpty().filter { it.oldVersion != null }.shouldBeEmpty()
      }
    }

    "a push that renames the group of a broken challenge keeps its old version" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        breakJavaChallenge()
        loader.check()

        val renamed = javaFiles(INCLUDED_DSL.replace("Java Tests", "New Name"))
        reader.push(included, "java3", renamed.edit(JAVA_FILE) { it.replace(";", "") })
        loader.check()
        served.last().java["New Name"]["StringListTest1"].isOldVersion shouldBe true
        served.last().computed().shouldBeEmpty()
      }
    }

    "a challenge that failed for a passing reason is tried again an hour later" {
      with(Server(store = FakeStore(storedContent()))) {
        Challenge.forgetFailures(time)
        loader.start()
        pushHookedJavaChallenge()
        whenRun { error("short of memory") }
        loader.check()
        whenRun { }
        served.last().oldVersions() shouldContainExactly ["StringListTest1"]
        loader.check()
        served.last().oldVersions() shouldContainExactly ["StringListTest1"]

        time += RETRY_INTERVAL
        loader.check()
        served.last().oldVersions().shouldBeEmpty()
        served.last().computed() shouldContainExactly ["StringListTest1"]
      }
    }

    "a challenge that becomes due for another try during a check keeps its old version until the next one" {
      val stored = storedContent().mapChallenges { if (it.name == "StringListTest1") it.copy(evaluated = null) else it }
      with(Server(store = FakeStore(stored))) {
        Challenge.forgetFailures(time)
        pushHookedJavaChallenge()
        pushHookedKotlinChallenge()
        // The Java challenge, which has no old version, fails 10 seconds before the Kotlin one
        whenRun {
          time += 10.seconds
          error("short of memory")
        }
        loader.start()
        served.last().oldVersions() shouldContainExactly ["StringArrayKtTest1"]

        // Only the Java challenge is due now, and the Kotlin one is by the time it has run
        time += RETRY_INTERVAL - 10.seconds
        whenRun { time += 10.seconds }
        loader.check()
        served.last().oldVersions() shouldContainExactly ["StringArrayKtTest1"]
        store.stored?.challenges.orEmpty().filter { it.evaluated == null }.map { it.name } shouldContainExactly
          ["StringArrayKtTest1"]

        loader.check()
        served.last().oldVersions().shouldBeEmpty()
        served.last().kotlin["Kotlin Tests"]["StringArrayKtTest1"].functionInfo().originalCode shouldContain HOOK
      }
    }

    "a visitor can open a challenge an hour after it failed for a passing reason" {
      with(Server(isCaching = false)) {
        Challenge.forgetFailures(time)
        pushHookedJavaChallenge()
        whenRun { error("short of memory") }
        loader.start()
        whenRun { }
        val challenge = served.single().java["Java Tests"]["StringListTest1"]
        shouldThrowAny { challenge.functionInfo() }.message.orEmpty() shouldContain "isn't run again"

        time += RETRY_INTERVAL
        challenge.functionInfo().invocationCount shouldBe 3
      }
    }

    "a restart goes on serving the old version of a broken challenge" {
      val store = FakeStore(storedContent())
      with(Server(store = store)) {
        loader.start()
        breakJavaChallenge()
        loader.check()
      }
      with(Server(store = store)) {
        breakJavaChallenge()
        val saves = store.saved.size
        loader.start()
        served.single().oldVersions() shouldContainExactly ["StringListTest1"]
        served.single().computed().shouldBeEmpty()
        store.saved shouldHaveSize saves
      }
    }

    "a challenge that failed for a passing reason replaces its old version after a restart" {
      val stored =
        storedContent().mapChallenges {
          if (it.name == "StringListTest1") it.copy(evaluated = null, oldVersion = it.evaluated) else it
        }
      with(Server(store = FakeStore(stored))) {
        loader.start()
        served.map { it.oldVersions() } shouldContainExactly [["StringListTest1"], []]
        served.last().computed() shouldContainExactly ["StringListTest1"]
        served.last().functionInfoMap.size shouldBe ALL.size
        store.stored?.evaluatedCount shouldBe ALL.size
      }
    }

    "a challenge whose file is deleted while the DSL still names it keeps its old version" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        reader.push(site, "site2", GitHubTestContent.files - KOTLIN_FILE)
        loader.check()
        served.last().oldVersions() shouldContainExactly ["StringArrayKtTest1"]
        served.last().computed().shouldBeEmpty()
      }
    }

    "a rebuild keeps the old version of a broken challenge" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        breakJavaChallenge()
        loader.rebuild(LOG_ID)
        served.last().computed() shouldContainExactlyInAnyOrder (ALL - "StringListTest1")
        served.last().oldVersions() shouldContainExactly ["StringListTest1"]
      }
    }

    "content in local files is loaded with its answers and never stored" {
      val stored = storedContent()
      siteFile.writeText(LOCAL_DSL)
      with(Server(store = FakeStore(stored))) {
        loader.start()
        served.last().names() shouldContainExactly ["float_test"]
        served.last().functionInfoMap.size shouldBe 1
        store.stored.shouldBeNull()
        served.last().origin.shouldBeNull()

        val calls = served.size
        loader.check()
        served shouldHaveSize calls
      }
    }

    "without a store, content is loaded and evaluated as it is served" {
      with(Server(isCaching = false)) {
        loader.start()
        served.single().names() shouldContainExactly ALL
        served.single().functionInfoMap.size shouldBe ALL.size
        store.saved.shouldBeEmpty()
      }
    }

    "a check tells the admin what it found" {
      with(Server(store = FakeStore(storedContent()))) {
        loader.start()
        adminLog { loader.check(it) } shouldContainExactly ["The content hasn't changed"]

        val source = GitHubTestContent.files.getValue("$PYTHON_DIR/boolean_array_test.py")
        reader.push(site, "site2", GitHubTestContent.files + ("$PYTHON_DIR/boolean_array_test_b.py" to source))
        with(adminLog { loader.check(it) }) {
          first() shouldStartWith "Loading content"
          this shouldContain "Evaluated 1/1 challenges"
          last() shouldStartWith "Loaded content"
        }

        reader.failure = IOException("GitHub is down")
        adminLog { loader.check(it) }.single() shouldContain "GitHub is down"
        reader.failure = null

        reader.push(included, "java2", javaFiles("this is not Kotlin"))
        adminLog { loader.check(it) }.last() shouldStartWith "Content load failed"
        adminLog { loader.check(it) } shouldContainExactly ["The content that failed to load hasn't changed"]
      }
    }

    "a check of content that isn't stored tells the admin how to load it again" {
      with(Server(isCaching = false)) {
        loader.start()
        adminLog { loader.check(it) }.single() shouldContain "Reset ReadingBat Content"
        served shouldHaveSize 1
      }
    }

    "without a store, a rebuild that can't load an include keeps the content being served" {
      with(Server(isCaching = false)) {
        loader.start()
        reader.push(included, "java2", javaFiles("this is not Kotlin"))
        loader.rebuild("")
        served.single().names() shouldContainExactly ALL
      }
    }

    "without a store, a first start with an include that fails still evaluates the rest" {
      with(Server(isCaching = false)) {
        reader.push(included, "java2", javaFiles("this is not Kotlin"))
        loader.start()
        served.single().functionInfoMap.size shouldBe ALL.size - 1
      }
    }

    "a DSL file that can't be loaded doesn't stop the loader" {
      siteFile.writeText("not Kotlin")
      with(Server()) {
        loader.start()
        served.shouldBeEmpty()
        siteFile.writeText(SITE_DSL)
        loader.check()
        served.last().names() shouldContainExactly ALL
      }
    }

    "a running loader checks for changes at the interval" {
      with(Server(store = FakeStore(storedContent()), checkInterval = 50.milliseconds)) {
        val job = launch { loader.run() }
        eventually(1.minutes) { served shouldHaveSize 1 }
        reader.push(site, "site2", GitHubTestContent.files + ("$KOTLIN_DIR/unused.txt" to "x"))
        eventually(1.minutes) {
          served.last().origin?.commits.orEmpty().map { it.sha } shouldContainExactly ["java1", "site2"]
        }
        job.cancelAndJoin()
      }
    }
  }

  private companion object {
    const val JAVA_FILE = "$JAVA_DIR/StringListTest1.java"
    const val KOTLIN_FILE = "$KOTLIN_DIR/StringArrayKtTest1.kt"
    const val PYTHON_FILE = "$PYTHON_DIR/float_test.py"
    const val STORED = "stored"
    const val HOOK = "readingbat.test.hook"
    const val LOG_ID = "log1"
    const val END = "end"
    val ALL = ["float_test", "boolean_array_test", "StringListTest1", "StringArrayKtTest1"]

    val SITE_DSL =
      """
      import com.pambrose.common.util.GitHubRepo
      import com.pambrose.common.util.OwnerType.Organization
      import com.readingbat.dsl.ReturnType.*
      import com.readingbat.dsl.eval
      import com.readingbat.dsl.readingBatContent

      val content =
        readingBatContent {
          repo = GitHubRepo(Organization, "readingbat", "readingbat-core")

          python {
            group("Python Tests") {
              packageName = "testcontent"
              challenge("float_test") { returnType = FloatType }
              includeFilesWithType = "boolean_array*.py" returns BooleanArrayType
            }
          }

          kotlin {
            srcPath = "src/test/kotlin"
            group("Kotlin Tests") {
              packageName = "com.readingbat.testcontent"
              challenge("StringArrayKtTest1") { returnType = StringArrayType }
            }
          }

          include(GitHubContent(Organization, "readingbat", "java-content").eval(this).java)
        }
      """.trimIndent()

    val INCLUDED_DSL =
      """
      import com.pambrose.common.util.GitHubRepo
      import com.pambrose.common.util.OwnerType.Organization
      import com.readingbat.dsl.readingBatContent

      val content =
        readingBatContent {
          java {
            repo = GitHubRepo(Organization, "readingbat", "java-content")
            srcPath = "src/test/java"
            group("Java Tests") {
              packageName = "com.readingbat.testcontent"
              includeFiles = "StringListTest1.java"
            }
          }
        }
      """.trimIndent()

    val LOCAL_DSL =
      """
      import com.pambrose.common.util.FileSystemSource
      import com.readingbat.dsl.ReturnType.*
      import com.readingbat.dsl.readingBatContent

      val content =
        readingBatContent {
          python {
            repo = FileSystemSource("../")
            group("Python Tests") {
              packageName = "testcontent"
              challenge("float_test") { returnType = FloatType }
            }
          }
        }
      """.trimIndent()
  }
}
