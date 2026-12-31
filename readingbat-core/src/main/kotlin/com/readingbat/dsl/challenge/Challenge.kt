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

package com.readingbat.dsl.challenge

import ch.obermuhlner.scriptengine.java.Isolation
import com.pambrose.common.util.AbstractRepo
import com.pambrose.common.util.FileSystemSource
import com.pambrose.common.util.GitHubRepo
import com.pambrose.common.util.ensureSuffix
import com.pambrose.common.util.md5Of
import com.pambrose.common.util.pathOf
import com.pambrose.common.util.runCatchingCancellable
import com.pambrose.common.util.toDoubleQuoted
import com.pambrose.common.util.toSingleQuoted
import com.pambrose.common.util.withLineNumbers
import com.readingbat.common.FunctionInfo
import com.readingbat.dsl.ChallengeGroup
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.dsl.LanguageType.Kotlin
import com.readingbat.dsl.LanguageType.Python
import com.readingbat.dsl.MarkdownParser
import com.readingbat.dsl.ReadingBatDslMarker
import com.readingbat.dsl.RepoRef
import com.readingbat.dsl.ReturnType
import com.readingbat.dsl.agentLaunchId
import com.readingbat.dsl.challenge.FailedEvaluations.RepeatedFailure
import com.readingbat.dsl.declaredReturnType
import com.readingbat.dsl.parse.JavaParse
import com.readingbat.dsl.parse.JavaParse.convertToScript
import com.readingbat.dsl.parse.JavaParse.deriveJavaReturnType
import com.readingbat.dsl.parse.JavaParse.extractJavaInvocations
import com.readingbat.dsl.parse.KotlinParse
import com.readingbat.dsl.parse.KotlinParse.convertToKotlinScript
import com.readingbat.dsl.parse.KotlinParse.extractKotlinFunction
import com.readingbat.dsl.parse.KotlinParse.extractKotlinInvocations
import com.readingbat.dsl.parse.PythonParse
import com.readingbat.dsl.parse.PythonParse.convertToPythonScript
import com.readingbat.dsl.parse.PythonParse.extractPythonFunction
import com.readingbat.dsl.parse.PythonParse.extractPythonInvocations
import com.readingbat.server.ChallengeName
import com.readingbat.server.Invocation
import com.readingbat.server.ScriptPools
import com.readingbat.server.ScriptPools.scriptTimeout
import com.readingbat.utils.toCapitalized
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.nio.file.Paths
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.reflect.typeOf
import kotlin.time.TimeSource
import kotlin.time.measureTime
import kotlin.time.measureTimedValue

/**
 * Base class for an individual programming challenge.
 *
 * A challenge corresponds to a single source file containing a function and its test invocations.
 * When loaded, the source code is parsed to extract the function body (shown to the user),
 * the invocations (used as test cases), and the correct answers (computed by evaluating the code
 * via a JSR-223 script engine).
 *
 * Challenges are created within a [ChallengeGroup] via the `challenge("name") { }` DSL block
 * or automatically through `includeFiles` / `includeFilesWithType` patterns.
 *
 * This is a sealed class with language-specific subclasses: [JavaChallenge], [KotlinChallenge],
 * and [PythonChallenge].
 *
 * @property challengeGroup the parent group containing this challenge
 * @property challengeName the challenge identifier, typically matching the source file name
 * @property replaceable whether this challenge can be replaced by a later definition with the same name
 */
@ReadingBatDslMarker
sealed class Challenge(
  val challengeGroup: ChallengeGroup<*>,
  val challengeName: ChallengeName,
  val replaceable: Boolean,
) {
  internal val challengeId = counter.incrementAndFetch()

  // Held while the challenge is evaluated, so that visitors who open it at the same time run its script once
  private val evaluating = Mutex()

  /** Whether this is an old version of the challenge, served because the newest one can't be evaluated. */
  internal var isOldVersion = false
    private set

  private val fqName by lazy { packageNameAsPath.ensureSuffix("/") + fileName.ensureSuffix(".${languageType.suffix}") }

  // Allow description updates only if not found in the Content.kt decl
  private val isDescriptionSetInDsl by lazy { description.isNotBlank() }
  internal val parsedDescription by lazy { MarkdownParser.toHtml(description) }
  internal val path by lazy { pathOf(languageName, groupName, challengeName) }

  /** The path of the source file from the root of its repo. */
  internal val sourcePath by lazy { pathOf(srcPath, fqName) }

  private val languageGroup get() = challengeGroup.languageGroup
  private val metrics get() = challengeGroup.languageGroup.metrics
  private val repo get() = languageGroup.repo
  private val branchName get() = languageGroup.branchName
  private val srcPath get() = languageGroup.srcPath
  internal val languageType get() = challengeGroup.languageType
  internal val languageName get() = languageType.languageName
  internal val groupName get() = challengeGroup.groupName
  protected val packageNameAsPath get() = challengeGroup.packageNameAsPath
  private val content get() = challengeGroup.languageGroup.content

  /** The list of correct answers for each invocation, computed by evaluating the challenge source code. */
  suspend fun correctAnswers() = functionInfo().correctAnswers

  /** Source file name. Defaults to `challengeName.suffix` but can be overridden in the DSL. */
  var fileName = "$challengeName.${languageType.suffix}"

  /** Optional URL or identifier for the equivalent CodingBat problem. */
  var codingBatEquiv = ""

  /** Optional Markdown description displayed above the challenge. Can also be set via `@desc` comments in the source. */
  var description = ""

  /**
   * Parses the challenge source [code] and evaluates it to produce a [FunctionInfo] containing
   * the function body, invocations, return type, and computed correct answers.
   */
  internal abstract suspend fun computeFunctionInfo(code: String): FunctionInfo

  /** Computes an MD5 hash uniquely identifying this challenge by its language, group, and name. */
  fun md5() = md5Of(languageName, groupName, challengeName)

  /** Computes an MD5 hash uniquely identifying a specific invocation of this challenge. */
  fun md5(invocation: Invocation) = md5Of(languageName, groupName, challengeName, invocation)

  // computeFunctionInfo is suspend (the script-pool engine borrow suspends), so this awaits it
  // directly instead of bridging through runBlocking. The blocking, CPU-bound script eval runs on
  // Dispatchers.IO so it does not block a request-serving dispatcher thread.
  private suspend fun measureParsing(code: String): FunctionInfo {
    val script = md5Of(languageName, declaredReturnType, code)
    // Read once: a reset that comes while the script runs replaces these, and mustn't get this run's failure
    val known = failures
    known[script]?.let { throw RepeatedFailure("$this failed earlier, so it isn't run again: ${it.message}", it) }

    val timer = metrics.challengeParseDuration.labelValues(agentLaunchId(), languageType.toString()).startTimer()
    return try {
      runCatchingCancellable { withContext(Dispatchers.IO) { computeFunctionInfo(code) } }
        .onFailure { e -> if (e is Exception) known.add(script, e) }
        .getOrThrow()
    } finally {
      timer.observeDuration()
    }
  }

  /**
   * Evaluates the source [code] and keeps the resulting [FunctionInfo] for [functionInfo] to return. If another call
   * is already evaluating it, waits for that one's result instead.
   */
  private suspend fun evaluate(code: String): FunctionInfo =
    evaluating.withLock { content.functionInfoMap.getOrPut(challengeId) { measureParsing(code) } }

  /** Gives this challenge the results of an evaluation done earlier, for [functionInfo] to return. */
  internal fun restore(funcInfo: FunctionInfo, evaluatedDescription: String, isOld: Boolean) {
    description = evaluatedDescription
    isOldVersion = isOld
    content.functionInfoMap[challengeId] = funcInfo
  }

  private suspend fun readRemoteSource(): String {
    val timer = metrics.challengeRemoteReadDuration.labelValues(agentLaunchId()).startTimer()
    try {
      return withContext(Dispatchers.IO) {
        when (val root = repo) {
          is GitHubRepo -> content.sources.read(RepoRef(root, branchName), sourcePath)
          else -> (root as AbstractRepo).file(pathOf(branchName, sourcePath)).content
        }
      }
    } finally {
      timer.observeDuration()
    }
  }

  private fun readLocalSource(): String {
    val fs = repo as FileSystemSource
    // Relative to the source root: since common-utils 4.x, file() resolves against pathPrefix
    // itself, so prepending it here as well doubles it -- harmless for "./", fatal for "../".
    val file = fs.file(pathOf(srcPath, packageNameAsPath, fileName))
    logger.info { """Fetching "${file.fileName}" from "${Paths.get("").toAbsolutePath()}""" }
    return file.content
  }

  private suspend fun readSource() = if (repo.remote) readRemoteSource() else readLocalSource()

  /**
   * Retrieves or computes the [FunctionInfo] for this challenge. Results are cached when running
   * in production or test mode, and always for a remote repo. Source code is fetched from the configured repo (local
   * or remote).
   */
  suspend fun functionInfo(): FunctionInfo =
    if (repo.remote || content.cacheChallenges) {
      // Compute outside computeIfAbsent's bin lock: the blocking network fetch + script eval must
      // not hold the ConcurrentHashMap lock. evaluate() has a lock of its own for each challenge.
      content.functionInfoMap[challengeId] ?: evaluate(readSource())
    } else {
      measureParsing(readSource())
    }

  /** Returns [functionInfo], or null if this challenge can't be evaluated. */
  internal suspend fun functionInfoOrNull(): FunctionInfo? =
    runCatchingCancellable { functionInfo() }
      .onFailure { e ->
        // A repeated failure was logged when it first happened, and pages can ask for this challenge many times
        if (e is RepeatedFailure) logger.debug { e.message } else logger.warn(e) { "$this is unavailable" }
      }
      .getOrNull()

  internal open fun validate() {
    if (challengeName.value.isEmpty())
      error(""""$challengeName" is empty""")
  }

  @Suppress("unused")
  private fun Any?.prettyQuote(capitalizePythonBooleans: Boolean = true, useDoubleQuotes: Boolean = false) =
    when {
      this is String -> if (languageType.useDoubleQuotes || useDoubleQuotes) toDoubleQuoted() else toSingleQuoted()
      capitalizePythonBooleans && this is Boolean && languageType.isPython -> toString().toCapitalized()
      else -> toString()
    }

  protected fun deriveDescription(code: String, commentPrefix: String) =
    if (isDescriptionSetInDsl) {
      description
    } else {
      code.lines().asSequence()
        .filter { it.startsWith(commentPrefix) && it.contains(DESC) }
        .map { it.replaceFirst(commentPrefix, "") }  // Remove comment prefix
        .map { it.replaceFirst(DESC, "") }           // Remove @desc
        .joinToString("\n") { it.trim() }                      // Strip leading and trailing spaces
        .also { logger.debug { """Assigning $challengeName description = "$it"""" } }
    }

  override fun toString() = "$languageName $groupName $challengeName"

  companion object {
    internal val logger = KotlinLogging.logger {}
    internal val counter = AtomicInt(0)
    internal const val DESC = "@desc "

    // The challenges that failed, by a hash of their script and return type. These outlast the content, since a push to
    // some other file doesn't end an endless loop, and a fix changes the hash.
    @Volatile
    private var failures = FailedEvaluations(TimeSource.Monotonic)

    /** Lets challenges that failed run again, in case one only ran out of time because the server was busy. */
    internal fun forgetFailures(timeSource: TimeSource = TimeSource.Monotonic) {
      failures = FailedEvaluations(timeSource)
    }

    internal fun challenge(
      challengeGroup: ChallengeGroup<*>,
      challengeName: ChallengeName,
      replaceable: Boolean,
    ) =
      when (challengeGroup.languageType) {
        Python -> PythonChallenge(challengeGroup, challengeName, replaceable)
        Java -> JavaChallenge(challengeGroup, challengeName, replaceable)
        Kotlin -> KotlinChallenge(challengeGroup, challengeName, replaceable)
      }
  }
}

/** A Java challenge. The return type is inferred from the source code at parse time. */
class JavaChallenge(
  challengeGroup: ChallengeGroup<*>,
  challengeName: ChallengeName,
  replaceable: Boolean,
) : Challenge(challengeGroup, challengeName, replaceable) {
  override suspend fun computeFunctionInfo(code: String): FunctionInfo {
    val lines =
      code.lines()
        .filterNot { it.startsWith("//") && it.contains(DESC) }
        .filterNot { it.trimStart().startsWith("package") }
    val funcCode = JavaParse.extractJavaFunction(challengeName, lines)
    val invocations = extractJavaInvocations(lines, JavaParse.svmRegex, JavaParse.javaEndRegex)
    val returnType = deriveJavaReturnType(challengeName, lines)
    val script = convertToScript(lines)

    logger.debug { "$challengeName return type: $returnType script: \n${script.withLineNumbers()}" }

    description = deriveDescription(code, "//")

    val timedValue =
      measureTimedValue {
        ScriptPools.javaScriptPool
          .eval(scriptTimeout) {
            assignIsolation(Isolation.IsolatedClassLoader) // https://github.com/eobermuhlner/java-scriptengine
            import(List::class.java)
            import(ArrayList::class.java)
            evalScript(script)
          }
      }

    val correctAnswers = timedValue.value ?: error("Null result for answers for $challengeName")
    logger.debug { "$challengeName computed answers in ${timedValue.duration}" }

    if (correctAnswers !is List<*>)
      error("Invalid type returned for $challengeName [${correctAnswers::class.java.simpleName}]")

    return FunctionInfo(this, Java.languageName, code, funcCode, invocations, returnType, correctAnswers)
  }

  override fun toString() = "JavaChallenge(packageName='$packageNameAsPath', fileName='$fileName')"
}

/** A Kotlin challenge. Requires an explicit `returnType` to be set in the DSL. */
class KotlinChallenge(
  challengeGroup: ChallengeGroup<*>,
  challengeName: ChallengeName,
  replaceable: Boolean,
) : Challenge(challengeGroup, challengeName, replaceable) {
  // User properties
  lateinit var returnType: ReturnType

  override fun validate() {
    super.validate()

    if (!this::returnType.isInitialized)
      error("$challengeName missing returnType value")
  }

  override suspend fun computeFunctionInfo(code: String): FunctionInfo {
    val lines =
      code.lines()
        .filterNot { it.startsWith("//") && it.contains(DESC) }
        .filterNot { it.trimStart().startsWith("package") }
    val strippedCode = lines.joinToString("\n")
    val funcCode = "\n${extractKotlinFunction(lines)}\n\n"
    val invocations = extractKotlinInvocations(lines, KotlinParse.funMainRegex, KotlinParse.kotlinEndRegex)
    val script = convertToKotlinScript(lines).also { logger.debug { "Kotlin: $it" } }
    val correctAnswers: MutableList<Any> = []

    logger.debug { "$challengeName return type: $returnType script: \n${script.withLineNumbers()}" }

    description = deriveDescription(code, "//")

    measureTime {
      ScriptPools.kotlinScriptPool
        .eval(scriptTimeout) {
          add(KotlinParse.VAR_NAME, correctAnswers, typeOf<Any>())
          eval(script)
        }
    }.also {
      logger.debug { "$challengeName computed answers in $it for: $correctAnswers" }
    }

    return FunctionInfo(
      this,
      Kotlin.languageName,
      strippedCode,
      funcCode,
      invocations,
      returnType,
      correctAnswers,
    )
  }

  override fun toString() =
    "KotlinChallenge(packageName='$packageNameAsPath', fileName='$fileName', returnType=$returnType)"
}

/** A Python challenge. Requires an explicit `returnType` to be set in the DSL. */
class PythonChallenge(
  challengeGroup: ChallengeGroup<*>,
  challengeName: ChallengeName,
  replaceable: Boolean,
) : Challenge(challengeGroup, challengeName, replaceable) {
  // User properties
  lateinit var returnType: ReturnType

  override fun validate() {
    super.validate()

    if (!this::returnType.isInitialized)
      error("$challengeName missing returnType value")
  }

  override suspend fun computeFunctionInfo(code: String): FunctionInfo {
    val lines = code.lines().filterNot { it.startsWith("#") && it.contains(DESC) }
    val funcCode = extractPythonFunction(lines)
    val invocations = extractPythonInvocations(lines, PythonParse.defMainRegex, PythonParse.ifMainEndRegex)
    val script = convertToPythonScript(lines)
    val correctAnswers: MutableList<Any> = []

    logger.debug { "$challengeName return type: $returnType script: \n${script.withLineNumbers()}" }

    description = deriveDescription(code, "#")

    measureTime {
      ScriptPools.pythonScriptPool
        .eval(scriptTimeout) {
          add(PythonParse.VAR_NAME, correctAnswers)
          eval(script)
        }
    }.also {
      logger.debug { "$challengeName computed answers in $it for: $correctAnswers" }
    }

    return FunctionInfo(this, Python.languageName, code, funcCode, invocations, returnType, correctAnswers)
  }

  override fun toString() =
    "PythonChallenge(packageName='$packageNameAsPath', fileName='$fileName', returnType=$returnType)"
}
