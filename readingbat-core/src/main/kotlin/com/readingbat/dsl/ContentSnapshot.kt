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
import com.pambrose.common.util.md5Of
import com.readingbat.common.FunctionInfo
import com.readingbat.common.KeyConstants.keyOf
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.dsl.challenge.Challenge.Companion.challenge
import com.readingbat.dsl.challenge.JavaChallenge
import com.readingbat.dsl.challenge.KotlinChallenge
import com.readingbat.dsl.challenge.PythonChallenge
import com.readingbat.server.ChallengeName
import com.readingbat.server.GroupName
import com.readingbat.server.Invocation
import kotlinx.serialization.Serializable
import java.io.FileNotFoundException
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * The result of evaluating the content DSL and its challenges, in a form that can be stored and turned back into a
 * [ReadingBatContent] without a script engine or GitHub.
 *
 * Increase [FORMAT_VERSION] with any change to these classes that a stored snapshot can't be read through.
 *
 * @property coreVersion the readingbat-core version that evaluated it
 * @property dslHash identifies the server's own DSL file, which isn't in any of [commits]
 * @property commits the commit each repo was read at
 */
@Serializable
internal data class ContentSnapshot(
  val coreVersion: String,
  val dslHash: String,
  val commits: List<RepoCommit>,
  val groups: List<GroupSnapshot>,
  val built: Instant = Clock.System.now(),
) {
  val challenges get() = groups.flatMap { it.challenges }

  val evaluatedCount get() = challenges.count { it.evaluated != null }

  /** Returns a copy with the answers that [previous] has for challenges whose key, and so whose answers, are the same. */
  fun withAnswersFrom(previous: ContentSnapshot?): ContentSnapshot {
    val known = previous?.challenges.orEmpty().associate { it.key to it.evaluated }
    return copy(
      groups =
        groups.map { group ->
          group.copy(challenges = group.challenges.map { it.copy(evaluated = it.key?.let(known::get)) })
        },
    )
  }

  /**
   * Creates the content this was made from. Its challenges have the answers stored here, and one that has none is
   * evaluated on first use, from [sources].
   */
  fun toContent(sources: ContentSources): ReadingBatContent =
    sources.whileCurrent { ReadingBatContent() }.also { content -> groups.forEach { it.addTo(content) } }

  /** Returns a copy with what [evaluate] returns for each challenge of [content], which this was turned into. */
  suspend fun evaluated(
    content: ReadingBatContent,
    evaluate: suspend ChallengeSnapshot.(Challenge) -> EvaluatedChallenge?,
  ): ContentSnapshot =
    copy(
      groups =
        groups.map { group ->
          val pairs = group.challenges.zip(content[group.languageType, group.groupName].challenges)
          group.copy(
            challenges = pairs.map { (stored, challenge) -> stored.copy(evaluated = stored.evaluate(challenge)) },
          )
        },
    )

  companion object {
    const val FORMAT_VERSION = 1
  }
}

@Serializable
internal data class GroupSnapshot(
  val languageType: LanguageType,
  val name: String,
  val namePrefix: String,
  val packageName: String,
  val description: String,
  val repo: RepoRef,
  val srcPath: String,
  val challenges: List<ChallengeSnapshot>,
) {
  val groupName get() = GroupName("$namePrefix$name")

  @Suppress("UNCHECKED_CAST")
  fun addTo(content: ReadingBatContent) {
    val source =
      LanguageGroup<Challenge>(content, languageType).also {
        it.repo = repo.toRepo()
        it.branchName = repo.branchName
        it.srcPath = srcPath
      }
    val group =
      ChallengeGroup(source, GroupName(name)).also {
        it.namePrefix = namePrefix
        it.packageName = packageName
        it.description = description
      }
    challenges.mapTo(group.challenges) { it.toChallenge(group) }
    (content.findLanguage(languageType) as LanguageGroup<Challenge>).addGroup(group)
  }
}

/**
 * @property description the description the DSL gave, if any; [EvaluatedChallenge.description] is the one to show
 * @property key identifies everything the answers depend on, or null if the challenge's file wasn't found
 * @property evaluated the answers, or null if they haven't been computed or couldn't be
 */
@Serializable
internal data class ChallengeSnapshot(
  val name: String,
  val fileName: String,
  val description: String,
  val codingBatEquiv: String,
  val returnType: ReturnType,
  val key: String?,
  val evaluated: EvaluatedChallenge? = null,
) {
  fun toChallenge(group: ChallengeGroup<*>): Challenge =
    challenge(group, ChallengeName(name), false).also {
      it.fileName = fileName
      it.description = description
      it.codingBatEquiv = codingBatEquiv
      when (it) {
        is JavaChallenge -> Unit
        is KotlinChallenge -> it.returnType = returnType
        is PythonChallenge -> it.returnType = returnType
      }
      evaluated?.restoreTo(it)
    }
}

/** What evaluating a challenge gave: the parts of its [FunctionInfo], and its description. */
@Serializable
internal data class EvaluatedChallenge(
  val description: String,
  val originalCode: String,
  val codeSnippet: String,
  val invocations: List<String>,
  val returnType: ReturnType,
  val answers: List<String>,
) {
  /** Gives [challenge] these answers, so that it is never evaluated. */
  fun restoreTo(challenge: Challenge) {
    val calls = invocations.map { Invocation(it) }
    val info = FunctionInfo.restored(challenge, originalCode, codeSnippet, calls, returnType, answers)
    challenge.restore(info, description)
  }
}

/** Evaluates this challenge, unless it already has been, and returns the result in its stored form. */
internal suspend fun Challenge.evaluated(): EvaluatedChallenge =
  functionInfo().let { info ->
    // Evaluating a challenge can set its description from the source, so read the description afterwards
    EvaluatedChallenge(
      description = description,
      originalCode = info.originalCode,
      codeSnippet = info.codeSnippet,
      invocations = info.invocations.map { it.value },
      returnType = info.returnType,
      answers = info.correctAnswers,
    )
  }

/** The return type the DSL gave. A Java challenge's is worked out from its source instead. */
internal val Challenge.declaredReturnType: ReturnType
  get() =
    when (this) {
      is JavaChallenge -> ReturnType.Runtime
      is KotlinChallenge -> returnType
      is PythonChallenge -> returnType
    }

/**
 * Returns this content as a snapshot, with no answers yet, or null if part of it isn't in a GitHub repo: nothing says
 * when such a part changes, so a stored copy could go stale unnoticed.
 */
internal fun ReadingBatContent.toSnapshot(coreVersion: String, dslHash: String): ContentSnapshot? {
  val groups = languages.flatMap { it.challengeGroups }.map { it.toSnapshot(coreVersion) ?: return null }
  return ContentSnapshot(coreVersion, dslHash, sources.commits, groups)
}

private fun ChallengeGroup<*>.toSnapshot(coreVersion: String): GroupSnapshot? {
  val root = languageGroup.repo as? GitHubRepo ?: return null
  // A challenge can be defined in one group and included in another, which wouldn't survive as part of this one
  if (challenges.any { it.challengeGroup !== this }) return null

  val repo = RepoRef(root, languageGroup.branchName)
  return GroupSnapshot(
    languageType = languageType,
    name = groupNameSuffix.value,
    namePrefix = namePrefix.ifBlank { "" },
    packageName = packageName,
    description = description,
    repo = repo,
    srcPath = languageGroup.srcPath,
    challenges = challenges.map { it.toSnapshot(coreVersion, repo) },
  )
}

private fun Challenge.toSnapshot(coreVersion: String, repo: RepoRef): ChallengeSnapshot {
  val source =
    try {
      challengeGroup.languageGroup.content.sources.read(repo, sourcePath)
    } catch (e: FileNotFoundException) {
      Challenge.logger.warn { "No source for challenge $this: ${e.message}" }
      null
    }
  return ChallengeSnapshot(
    name = challengeName.value,
    fileName = fileName,
    description = description,
    codingBatEquiv = codingBatEquiv,
    returnType = declaredReturnType,
    key =
      source?.let {
        keyOf(coreVersion, languageType, challengeName, sourcePath, declaredReturnType, md5Of(description), md5Of(it))
      },
  )
}
