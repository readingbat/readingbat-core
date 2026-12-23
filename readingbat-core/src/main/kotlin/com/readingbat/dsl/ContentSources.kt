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

import com.pambrose.common.util.ContentSource
import com.pambrose.common.util.GitHubFile
import com.pambrose.common.util.md5Of
import com.pambrose.common.util.pathOf
import com.readingbat.common.FunctionInfo
import kotlinx.serialization.Serializable
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What content was made from. The same inputs give the same content, and the same failures.
 *
 * @property coreVersion the version of readingbat-core
 * @property dslHash identifies the server's own DSL file, which isn't in any of [repos]
 */
@Serializable
internal data class BuildInputs(val coreVersion: String, val dslHash: String, val repos: List<RepoInputs>) {
  /** The commit each repo was read at. */
  val commits get() = repos.map { it.commit }

  /** Returns these inputs at [heads], for commits that have the same ones. */
  fun movedTo(heads: List<RepoCommit>): BuildInputs =
    copy(repos = repos.map { input -> input.copy(commit = heads.single { it.repo == input.commit.repo }) })
}

/**
 * What content got from a repo at [commit].
 *
 * @property paths the files read, found or not, and the directories listed, which end in a slash
 * @property hash identifies what was in [paths]
 */
@Serializable
internal data class RepoInputs(val commit: RepoCommit, val paths: List<String>, val hash: String)

/**
 * Reads the files of one [ReadingBatContent], and of the contents it includes, with each GitHub repo at a single commit,
 * and keeps the results of evaluating them.
 *
 * A repo's commit is looked up when its files are first needed and kept from then on, so a push that lands in the
 * middle of a load can't mix two versions of a repo.
 *
 * @param commits the commits to read the repos at, for content restored from a snapshot
 * @param pinned whether to read every file from its repo's commit. When false, a file is read from the branch unless
 *   the repo has already been downloaded, since that needs the GitHub API and so credentials
 */
internal class ContentSources(
  private val reader: RepoReader = GitHubReader,
  commits: Collection<RepoCommit> = [],
  private val pinned: Boolean = false,
) {
  private class Download(val commit: RepoCommit, val files: Map<String, String>) {
    val pathsRead: MutableSet<String> = ConcurrentHashMap.newKeySet()
  }

  private val shas = commits.associate { it.repo to it.sha }
  private val downloads = ConcurrentHashMap<RepoRef, Download>()

  /** Why each include that couldn't be loaded failed. An include that fails is replaced with empty content. */
  val failures: MutableList<Throwable> = CopyOnWriteArrayList()

  /** The results for each challenge evaluated so far, by its id. */
  val functionInfoMap = ConcurrentHashMap<Int, FunctionInfo>()

  /** What has been read from each repo. One that was only given a commit, or compared, isn't among them. */
  val inputs: List<RepoInputs>
    get() =
      downloads.values
        .filter { it.pathsRead.isNotEmpty() }
        .map { download ->
          val paths = download.pathsRead.sorted()
          RepoInputs(download.commit, paths, hashOf(download.files, paths))
        }
        .sortedBy { it.commit.toString() }

  /** Whether reading what [inputs] names would give the same here, at what may be another commit of its repo. */
  fun hasSame(inputs: RepoInputs): Boolean =
    inputs.commit.let { (repo, sha) ->
      shas[repo] == sha || hashOf(download(repo).files, inputs.paths) == inputs.hash
    }

  /** Throws an exception if an include failed, since the empty content in its place would look like what the repo holds. */
  fun requireComplete() {
    failures.firstOrNull()?.let { throw IllegalStateException("Unable to load all of the content", it) }
  }

  private fun download(repo: RepoRef) =
    downloads.computeIfAbsent(repo) {
      val commit = RepoCommit(repo, shas[repo] ?: reader.headSha(repo))
      Download(commit, reader.files(commit))
    }

  /** Returns the names of the files directly in [repo]'s directory [dir], or an empty list if there is none. */
  fun fileNames(repo: RepoRef, dir: String): List<String> {
    val path = "${normalize(dir)}/"
    return download(repo).apply { pathsRead += path }.files.namesIn(path)
  }

  /** Returns the text of [repo]'s file at [path]. */
  fun read(repo: RepoRef, path: String): String {
    val normalized = normalize(path)
    if (!pinned && !downloads.containsKey(repo))
      return reader.file(repo, normalized)

    return download(repo).apply { pathsRead += normalized }.files[normalized]
      ?: throw FileNotFoundException("$path is not in $repo")
  }

  /** Returns the text of [source], through [read] if it is a file in a GitHub repo. */
  fun read(source: ContentSource): String =
    if (source is GitHubFile)
      read(RepoRef(source.repo, source.branchName), pathOf(source.srcPath, source.fileName))
    else
      source.content

  /**
   * Runs [block] with these as the sources of each [ReadingBatContent] it creates on this thread. That is how they
   * reach the contents that a DSL script creates, since a script can't be handed anything.
   */
  fun <T> whileCurrent(block: () -> T): T {
    val previous = current.get()
    current.set(this)
    try {
      return block()
    } finally {
      if (previous == null) current.remove() else current.set(previous)
    }
  }

  companion object {
    private val current = ThreadLocal<ContentSources?>()

    fun currentOrNew(): ContentSources = current.get() ?: ContentSources()

    private fun hashOf(files: Map<String, String>, paths: List<String>) =
      md5Of(
        paths.joinToString("\n") { path ->
          "$path ${if (path.endsWith("/")) files.namesIn(path).sorted() else files[path]?.let { md5Of(it) }}"
        },
      )

    /** Returns the names of the files directly in the directory [path], which ends in a slash. */
    private fun Map<String, String>.namesIn(path: String) =
      keys.filter { it.startsWith(path) }.map { it.removePrefix(path) }.filterNot { it.contains("/") }

    // Archive paths have no "." or empty segments, which srcPath and packageName can bring in
    private fun normalize(path: String) = path.split("/").filterNot { it.isEmpty() || it == "." }.joinToString("/")
  }
}
