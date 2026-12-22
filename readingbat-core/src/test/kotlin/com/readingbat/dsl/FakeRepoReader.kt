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

import com.pambrose.common.util.OwnerType

/** A [RepoReader] over in-memory repos, which counts what is asked of it. */
internal class FakeRepoReader : RepoReader {
  private val heads: MutableMap<RepoRef, String> = mutableMapOf()
  private val commits: MutableMap<RepoCommit, Map<String, String>> = mutableMapOf()

  /** Thrown by every call while set, as GitHub being down would be. */
  var failure: Exception? = null

  var headCalls = 0
  var filesCalls = 0
  val filesRead: MutableList<String> = []

  /** Makes [files] the contents of [repo]'s newest commit. */
  fun push(repo: RepoRef, sha: String, files: Map<String, String>) {
    heads[repo] = sha
    commits[RepoCommit(repo, sha)] = files
  }

  override fun headSha(repo: RepoRef): String {
    headCalls++
    failure?.let { throw it }
    return heads[repo] ?: error("Unknown repo $repo")
  }

  override fun files(commit: RepoCommit): Map<String, String> {
    filesCalls++
    failure?.let { throw it }
    return commits[commit] ?: error("Unknown commit $commit")
  }

  override fun file(repo: RepoRef, path: String): String {
    filesRead += path
    failure?.let { throw it }
    return commits.getValue(RepoCommit(repo, heads.getValue(repo))).getValue(path)
  }

  companion object {
    fun repoRef(repoName: String, branchName: String = "master") =
      RepoRef(OwnerType.Organization, "readingbat", repoName, branchName)
  }
}
