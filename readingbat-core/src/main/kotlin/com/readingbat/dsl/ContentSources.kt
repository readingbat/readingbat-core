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
import com.pambrose.common.util.pathOf
import com.readingbat.common.FunctionInfo
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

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
  private val shas = ConcurrentHashMap(commits.associate { it.repo to it.sha })
  private val filesByRepo = ConcurrentHashMap<RepoRef, Map<String, String>>()

  /** Why each include that couldn't be loaded failed. An include that fails is replaced with empty content. */
  val failures: MutableList<Throwable> = CopyOnWriteArrayList()

  /** The results for each challenge evaluated so far, by its id. */
  val functionInfoMap = ConcurrentHashMap<Int, FunctionInfo>()

  /** The commit of each repo downloaded so far. One that was given a commit but never needed isn't among them. */
  val commits: List<RepoCommit>
    get() = filesByRepo.keys.map { RepoCommit(it, shas.getValue(it)) }.sortedBy { it.toString() }

  private fun files(repo: RepoRef) =
    filesByRepo.computeIfAbsent(repo) {
      reader.files(RepoCommit(repo, shas.computeIfAbsent(repo) { reader.headSha(repo) }))
    }

  /** Returns the names of the files directly in [repo]'s directory [dir], or an empty list if there is none. */
  fun fileNames(repo: RepoRef, dir: String): List<String> {
    val prefix = "${normalize(dir)}/"
    return files(repo).keys
      .filter { it.startsWith(prefix) }
      .map { it.removePrefix(prefix) }
      .filterNot { it.contains("/") }
  }

  /** Returns the text of [repo]'s file at [path]. */
  fun read(repo: RepoRef, path: String): String =
    if (pinned || filesByRepo.containsKey(repo))
      files(repo)[normalize(path)] ?: throw FileNotFoundException("$path is not in $repo")
    else
      reader.file(repo, normalize(path))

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

    // Archive paths have no "." or empty segments, which srcPath and packageName can bring in
    private fun normalize(path: String) = path.split("/").filterNot { it.isEmpty() || it == "." }.joinToString("/")
  }
}
