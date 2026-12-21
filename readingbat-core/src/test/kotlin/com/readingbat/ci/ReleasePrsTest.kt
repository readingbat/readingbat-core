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

package com.readingbat.ci

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

/**
 * scripts/release-prs.sh, the signed-commit check make release-check runs, across the switch to develop (AGENTS.md's
 * Branches and Signed commits). Each case builds a throwaway repository whose origin is a local bare repository, signs
 * with a key made for the test, and answers the script's GitHub lookups with a stub gh, so it runs offline.
 */
class ReleasePrsTest : StringSpec() {
  init {
    // The first release from develop walks back to the last release and meets every pull request merged into master
    // before the switch.
    "a pull request merged into master before the switch should pass on develop" {
      releasePrsRepo {
        val (d1, _) = afterTheSwitch()
        val (code, out) = releasePrs(d1)
        withClue(out) {
          code shouldBe 0
          out shouldContain Regex("""#1 +Before the switch \(pambrose\): signed""")
          out shouldContain Regex("""#2 +After the switch \(pambrose\): signed""")
        }
      }
    }

    "an unsigned commit in a develop pull request should fail" {
      releasePrsRepo {
        val (d1, s2) = afterTheSwitch(signed = false)
        val (code, out) = releasePrs(d1)
        withClue(out) {
          code shouldNotBe 0
          out shouldContain "#2"
          out shouldContain "unsigned ${short(s2)} Change 3 to after.txt, by Test"
          // The merge-back hint is for a pull request that brings another branch's, not for every failure
          out shouldNotContain "Hotfixes in AGENTS.md"
        }
      }
    }

    "a pull request merged into another branch should fail" {
      releasePrsRepo {
        val (d1, _) = afterTheSwitch(base = "feature-x")
        val (code, out) = releasePrs(d1)
        withClue(out) {
          code shouldNotBe 0
          out shouldContain "GitHub doesn't list it as merged into develop or master"
        }
      }
    }

    // The merge-back brings master's squash commits, which GitHub signed, into develop. The last release holds a
    // released hotfix's, so they are skipped.
    "the merge-back of a released hotfix should pass" {
      releasePrsRepo {
        val (d2, _) = hotfixMergedBack(released = true)
        val (code, out) = releasePrs(d2)
        withClue(out) {
          code shouldBe 0
          out shouldContain Regex("""#4 +Merge master into develop \(pambrose\): signed""")
          out shouldContain Regex("""#2 +Add a page \(pambrose\): signed""")
          out shouldNotContain "#3 "
        }
      }
    }

    "the merge-back of an unreleased hotfix should fail until RELEASE_ACCEPT_PRS names it" {
      releasePrsRepo {
        val (d2, m1) = hotfixMergedBack(released = false)
        releasePrs(d2).let { (code, out) ->
          withClue(out) {
            code shouldNotBe 0
            // What accepting #4 takes on: the hotfix's own commit, named with its pull request and author
            out shouldContain
              "unsigned ${short(m1)} Fix a session crash (#3), by Test: #3's merge into master, which 3.8.0 doesn't hold"
            out shouldContain "#4 brings pull requests merged into master that 3.8.0 doesn't hold"
            out shouldContain "Hotfixes in AGENTS.md"
          }
        }
        releasePrs(d2, accepted = "4").let { (code, out) ->
          withClue(out) {
            code shouldBe 0
            out shouldContain Regex("""#4 +Merge master into develop \(pambrose\): accepted by RELEASE_ACCEPT_PRS""")
          }
        }
      }
    }

    // The last release's commits are skipped only in the pull request that brings the whole release: one that brings
    // part of it, here hotfix #3 without #4, which reverted it, would publish a change no release holds.
    "a pull request that brings part of the last release should fail" {
      releasePrsRepo {
        val root = commit("README.md")
        release("3.8.0", root)
        switch(DEVELOP, root)
        switch("hotfix/session-crash", MASTER)
        val m3 = squashMerge(commit("fix.txt"), MASTER, 3, "Fix a session crash")
        switch("hotfix/revert-the-fix", MASTER)
        val m4 = squashMerge(remove("fix.txt"), MASTER, 4, "Revert the session crash fix")
        release("3.8.1", m4)
        val d5 = squashMerge(m3, DEVELOP, 5, "Bring back the fix")
        switch("merge-master-into-develop", d5)
        val d6 = mergeCommit(maintainerMerge(MASTER), DEVELOP, 6, "Merge master into develop")
        val (code, out) = releasePrs(d6)
        withClue(out) {
          code shouldNotBe 0
          out shouldContain
            "unsigned ${short(m3)} Fix a session crash (#3), by Test: #3's merge into master, which 3.8.1 holds"
          out shouldContain "#5 brings commits 3.8.1 holds without bringing 3.8.1 itself"
          out shouldContain Regex("""#6 +Merge master into develop \(pambrose\): signed""")
        }
      }
    }

    // make release RELEASE_BRANCH=master walks master, whose history since the last release holds only hotfixes.
    "a hotfix release from master should pass" {
      releasePrsRepo {
        val root = commit("README.md")
        release("3.8.0", root)
        switch("hotfix/session-crash", root)
        val m1 = squashMerge(commit("fix.txt"), MASTER, 3, "Fix a session crash")
        val (code, out) = releasePrs(m1)
        withClue(out) {
          code shouldBe 0
          out shouldContain Regex("""#3 +Fix a session crash \(pambrose\): signed""")
        }
      }
    }
  }

  private fun releasePrsRepo(block: ReleasePrsRepo.() -> Unit) {
    val dir = createTempDirectory("release-prs").toFile()
    try {
      ReleasePrsRepo(dir).block()
    } finally {
      dir.deleteRecursively()
    }
  }

  // master: root (released as 3.8.0), then #1 squash-merged before develop existed. develop branches from there, and
  // #2 merges into it, its commit signed or not, and GitHub listing its base as base. Returns #2's merge and commit.
  private fun ReleasePrsRepo.afterTheSwitch(
    signed: Boolean = true,
    base: String = DEVELOP,
  ): Pair<String, String> {
    val root = commit("README.md")
    release("3.8.0", root)
    switch("before-the-switch", root)
    val m1 = squashMerge(commit("before.txt"), MASTER, 1, "Before the switch")
    switch(DEVELOP, m1)
    switch("after-the-switch", DEVELOP)
    val s2 = commit("after.txt", signed)
    return squashMerge(s2, DEVELOP, 2, "After the switch", base) to s2
  }

  // develop gets #2 while hotfix #3 merges into master, which is released as 3.8.1 or not. The maintainer's signed
  // merge of master, on a branch of develop, then merges into develop with a merge commit (#4). Returns that commit and
  // #3's squash commit.
  private fun ReleasePrsRepo.hotfixMergedBack(released: Boolean): Pair<String, String> {
    val root = commit("README.md")
    release("3.8.0", root)
    switch(DEVELOP, root)
    switch("add-a-page", DEVELOP)
    val d1 = squashMerge(commit("page.txt"), DEVELOP, 2, "Add a page")
    switch("hotfix/session-crash", MASTER)
    val m1 = squashMerge(commit("fix.txt"), MASTER, 3, "Fix a session crash")
    if (released) release("3.8.1", m1)
    switch("merge-master-into-develop", d1)
    return mergeCommit(maintainerMerge(MASTER), DEVELOP, 4, "Merge master into develop") to m1
  }

  /**
   * A repository whose commits are signed, or not, with a key made for the test, in a directory the test deletes.
   * Every process runs without the machine's git config, so its 1Password signing never applies, and with a stub gh
   * that answers `gh api repos/{owner}/{repo}/commits/<sha>/pulls` from the pull requests recorded here.
   */
  private class ReleasePrsRepo(
    private val dir: File,
  ) {
    private val origin = dir.resolve("origin.git")
    private val work = dir.resolve("work")
    private val pulls = dir.resolve("pulls").apply { mkdirs() }
    private val stubs = dir.resolve("bin").apply { mkdirs() }
    private val metadata = dir.resolve("maven-metadata.xml")
    private val key = dir.resolve("key")
    private val globalConfig = dir.resolve("gitconfig").apply { writeText("") }
    private val env =
      mapOf(
        "GIT_CONFIG_GLOBAL" to globalConfig.path,
        "GIT_CONFIG_NOSYSTEM" to "1",
        "GIT_TERMINAL_PROMPT" to "0",
        "HOME" to dir.path,
        "PATH" to "${stubs.path}${File.pathSeparator}${System.getenv("PATH")}",
        "FAKE_GH_PULLS" to pulls.path,
      )
    private var changes = 0

    init {
      run(dir, "ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-C", EMAIL, "-f", key.path)
      val signers = dir.resolve("allowed_signers")
      signers.writeText("$EMAIL namespaces=\"git\" ${dir.resolve("key.pub").readText().trim()}\n")
      stubs.resolve("gh").apply {
        writeText(GH_STUB)
        setExecutable(true)
      }
      run(dir, "git", "init", "-q", "--bare", "-b", MASTER, origin.path)
      run(dir, "git", "init", "-q", "-b", MASTER, work.path)
      val config: List<Pair<String, String>> =
        [
          "user.name" to "Test",
          "user.email" to EMAIL,
          "commit.gpgsign" to "false",
          "tag.gpgSign" to "false",
          "gpg.format" to "ssh",
          "user.signingkey" to key.path,
          "gpg.ssh.allowedSignersFile" to signers.path,
        ]
      config.forEach { (name, value) -> git("config", name, value) }
      git("remote", "add", "origin", origin.path)
    }

    // Commits a change to file on the current branch, signed or not
    fun commit(
      file: String,
      signed: Boolean = true,
    ): String {
      changes += 1
      work.resolve(file).writeText("change $changes\n")
      git("add", file)
      val args: MutableList<String> = ["commit", "-q", "-m", "Change $changes to $file"]
      if (signed) args += "-S"
      git(*args.toTypedArray())
      return git("rev-parse", "HEAD")
    }

    // Commits the removal of file on the current branch, signed
    fun remove(file: String): String {
      git("rm", "-q", file)
      git("commit", "-q", "-S", "-m", "Remove $file")
      return git("rev-parse", "HEAD")
    }

    fun switch(
      branch: String,
      from: String? = null,
    ) {
      if (from == null) git("switch", "-q", branch) else git("switch", "-q", "-c", branch, from)
    }

    fun short(sha: String): String = git("rev-parse", "--short", sha)

    // What GitHub's squash merge makes: one unsigned commit on into holding the pull request's changes
    fun squashMerge(
      prHead: String,
      into: String,
      number: Int,
      title: String,
      base: String = into,
    ): String {
      switch(into)
      git("merge", "-q", "--squash", prHead)
      git("commit", "-q", "-m", "$title (#$number)")
      return pullRequest(git("rev-parse", "HEAD"), prHead, number, title, base)
    }

    // What GitHub's "Create a merge commit" makes: an unsigned merge of the pull request's head into into
    fun mergeCommit(
      prHead: String,
      into: String,
      number: Int,
      title: String,
    ): String {
      switch(into)
      git("merge", "-q", "--no-ff", "--no-edit", prHead)
      return pullRequest(git("rev-parse", "HEAD"), prHead, number, title, into)
    }

    // The maintainer's signed merge of other into the current branch
    fun maintainerMerge(other: String): String {
      git("merge", "-q", "--no-ff", "-S", "-m", "Merge master into develop", other)
      return git("rev-parse", "HEAD")
    }

    // Tags at as version with a signed tag, as make release-tag does, and makes it the release Maven Central lists
    fun release(
      version: String,
      at: String,
    ) {
      git("tag", "-s", version, "-m", "Release $version", at)
      git("push", "-q", "origin", "refs/tags/$version")
      metadata.writeText("<metadata><versioning><release>$version</release></versioning></metadata>\n")
    }

    fun releasePrs(
      head: String,
      accepted: String = "",
    ): Pair<Int, String> =
      exec(work, "bash", SCRIPT.path, "file://${metadata.absolutePath}", head, "$DEVELOP $MASTER", accepted)

    // Records the pull request GitHub would name for the commit sha, and its head as refs/pull/<number>/head on origin
    private fun pullRequest(
      sha: String,
      prHead: String,
      number: Int,
      title: String,
      base: String,
    ): String {
      git("push", "-q", "origin", "$prHead:refs/pull/$number/head")
      pulls.resolve("$sha.json").writeText(
        """[{"number":$number,"user":{"login":"pambrose"},"head":{"sha":"$prHead"},"base":{"ref":"$base"},""" +
          """"merged_at":"2026-12-20T12:00:00Z","title":"$title","merge_commit_sha":"$sha"}]""",
      )
      return sha
    }

    private fun git(vararg args: String): String = run(work, "git", *args)

    private fun run(
      cwd: File,
      vararg command: String,
    ): String {
      val (code, out) = exec(cwd, *command)
      check(code == 0) { "${command.joinToString(" ")} failed with $code:\n$out" }
      return out.trim()
    }

    private fun exec(
      cwd: File,
      vararg command: String,
    ): Pair<Int, String> {
      val out = File.createTempFile("out", ".txt", dir)
      val process =
        ProcessBuilder(*command)
          .directory(cwd)
          .redirectErrorStream(true)
          .redirectOutput(out)
          .apply {
            environment().keys.removeIf { it.startsWith("GIT_") }
            environment().putAll(env)
          }.start()
      if (!process.waitFor(TIMEOUT_SECS, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        error("${command.joinToString(" ")} timed out")
      }
      return process.exitValue() to out.readText().also { out.delete() }
    }
  }

  companion object {
    private const val DEVELOP = "develop"
    private const val MASTER = "master"
    private const val EMAIL = "test@example.com"
    private const val TIMEOUT_SECS = 30L
    private val SCRIPT = File("../scripts/release-prs.sh").canonicalFile

    // Stands in for: gh api repos/{owner}/{repo}/commits/<sha>/pulls --jq <expr>
    private val GH_STUB =
      """
      |#!/usr/bin/env bash
      |sha=${'$'}{2%/pulls}
      |sha=${'$'}{sha##*/}
      |file="${'$'}FAKE_GH_PULLS/${'$'}sha.json"
      |if [ ! -f "${'$'}file" ]; then
      |  echo "No commit found for SHA: ${'$'}sha" >&2
      |  exit 1
      |fi
      |exec jq -r "${'$'}4" "${'$'}file"
      |
      """.trimMargin()
  }
}
