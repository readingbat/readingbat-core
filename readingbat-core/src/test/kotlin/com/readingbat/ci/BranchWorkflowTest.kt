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
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainInOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Pull requests go to develop, and master holds the last release, which make release fast-forwards it to (AGENTS.md's
 * Branches). This pins what that rests on: the branches the workflows run on, Dependabot's target, the Base Branch
 * check, and the release's fast-forward. The tests run in readingbat-core/, so the repository's files are under ROOT.
 */
class BranchWorkflowTest : StringSpec() {
  init {
    // One that left out develop would never check what is merged, nor the commit release-check reads, and one that
    // left out master would never check a hotfix. Dependency submission is the exception: it runs on master alone, so
    // Dependabot alerts describe the last release, which is what consumers run.
    "every workflow a push or pull request runs should run on develop and master" {
      val triggers =
        workflows().flatMap { file ->
          triggers(file.readLines()).map { (event, on) -> Triple(file.name, event, on) }
        }
      triggers.map { (name, event, _) -> "$name $event" } shouldContainAll
        [
          "base-branch.yml pull_request",
          "dependency-submission.yml push",
          "docs.yml push",
          "tailwind-css.yml push",
          "tailwind-css.yml pull_request",
          "test.yml push",
          "test.yml pull_request",
          "zizmor.yml push",
          "zizmor.yml pull_request",
        ]

      triggers.single { (name, event, _) -> name == DEPENDENCY_SUBMISSION && event == "push" }.third shouldBe
        setOf(MASTER)
      triggers.filterNot { (name, _, on) -> name == DEPENDENCY_SUBMISSION || on == BOTH }.shouldBeEmpty()
    }

    // The live site describes the last release, so a push to develop builds it and only master deploys it. The pages
    // concurrency group sits on the deploy job, so a build on develop never waits behind a deploy.
    "the docs site should deploy from master alone" {
      val docs = WORKFLOWS.resolve("docs.yml").readText()
      val deploy = docs.substringAfter("\n  deploy:\n")
      deploy.lines().first() shouldBe "    if: $ON_MASTER"
      deploy shouldContain "group: pages"
      deploy shouldContain "uses: actions/deploy-pages@"
      docs.substringBefore("\njobs:") shouldNotContain "concurrency:"
      docs.substringBefore("\n  deploy:\n") shouldContain
        Regex("""- if: ${Regex.escape(ON_MASTER)}\n +uses: actions/upload-pages-artifact@""")
    }

    // setup-gradle saves its cache on the default branch alone unless told otherwise, so pull requests to develop would
    // restore one as old as the last release.
    "every setup-gradle step should save its cache on develop and master" {
      val steps =
        workflows().flatMap { file ->
          file.readText().split("uses: gradle/actions/setup-gradle@").drop(1).map { file.name to it.lines().take(3) }
        }
      steps.map { (name, _) -> name }.toSet() shouldBe
        setOf("advisories.yml", "docs.yml", "tailwind-css.yml", "test.yml")
      steps.filterNot { (_, lines) -> lines.last().trim() == CACHE_READ_ONLY }.map { (name, _) -> name }.shouldBeEmpty()
    }

    // An advisory can be published at any time against a library already here, so on a push or a pull request the check
    // would fail changes that have nothing to do with it. make release runs it once release-check has vetted the
    // checkout, whose Gradle build it is the first step to run, and before the long build and test run.
    "the advisory check should run weekly and in a release, but for no push or pull request" {
      val workflow = WORKFLOWS.resolve("advisories.yml").readLines()
      triggers(workflow).keys.shouldBeEmpty()
      workflow shouldContainInOrder ["on:", "  schedule:", "  workflow_dispatch:"]
      workflow.map { it.trim() } shouldContain "run: make advisories"

      recipe("advisories") shouldBe ["./gradlew advisories"]
      recipe("release").filter { it.startsWith("$(MAKE)") }.take(3) shouldBe
        ["$(MAKE) release-check", "$(MAKE) advisories", "$(MAKE) ci-build"]
    }

    // Dependabot's version updates go where pull requests go. Its security updates ignore target-branch and always
    // open against master, where the Base Branch check fails them until they are retargeted.
    "every Dependabot update should go to develop" {
      val updates = ROOT.resolve(".github/dependabot.yml").readText().split("\n  - package-ecosystem: ").drop(1)
      updates.map { it.lines().first() } shouldBe ["github-actions"]
      updates.filterNot { "\n    target-branch: develop\n" in it }.map { it.lines().first() }.shouldBeEmpty()
    }

    // GitHub offers master as a new pull request's base, so the Base Branch check, which master's branch protection
    // requires, fails one into master unless it comes from a hotfix/ branch. Its script runs here as the workflow runs
    // it, with the event's branch names in its environment. It runs for an edit too, so retargeting a pull request to
    // develop replaces its failed run with a passing one.
    "the Base Branch check should let only a hotfix branch's pull request into master" {
      val workflow = WORKFLOWS.resolve("base-branch.yml").readText()
      workflow shouldContain "types: [opened, reopened, synchronize, edited]"
      val script = workflow.substringAfter("        run: |\n").trimIndent()
      withClue("the branch names are read from the environment, never expanded into the script") {
        script shouldNotContain "\${{"
      }

      // Each case is a pull request's base, its branch, and whether the check passes it.
      [
        Triple(DEVELOP, "add-a-page", true),
        Triple(DEVELOP, "hotfix/session-crash", true),
        Triple(MASTER, "hotfix/session-crash", true),
        Triple(MASTER, "add-a-page", false),
        Triple(MASTER, DEVELOP, false),
        Triple(MASTER, "dependabot/github_actions/github-actions-abc123", false),
        Triple(MASTER, "hotfix", false),
        Triple(MASTER, "fix/hotfix/session-crash", false),
      ].forEach { (base, head, passes) ->
        withClue("a pull request from $head into $base") {
          passesBaseBranch(script, base, head) shouldBe passes
        }
      }
    }

    // make release cuts a release on develop and moves master to it only by a fast-forward: release-check fails a
    // release master couldn't fast-forward to, and release-promote's push is never forced, so it can't drop a hotfix.
    // It runs last, once Maven Central has the version and its signed tag exists, since master's push deploys the docs
    // site. The docs site's build, not its deploy, is what a release commit on develop must have passed.
    "a release should be cut from develop and fast-forward master to it" {
      val makefile = ROOT.resolve("Makefile").readLines()
      makefile shouldContainInOrder ["RELEASE_BRANCH ?= develop", "RELEASED_BRANCH := master"]
      makefile shouldContain "MERGE_BRANCHES := develop master"
      recipe("release-check").joinToString("\n") shouldContain
        "git merge-base --is-ancestor origin/$(RELEASED_BRANCH) HEAD"
      recipe("release-prs").joinToString("\n") shouldContain "\"$(MERGE_BRANCHES)\""
      makefile.joinToString("\n").let {
        it shouldContain "docs.yml/build"
        it shouldNotContain "docs.yml/deploy"
      }
      recipe("release").filter { it.startsWith("$(MAKE)") }.takeLast(3) shouldBe
        ["$(MAKE) publish-maven-central", "$(MAKE) release-tag", "$(MAKE) release-promote"]

      val promote = recipe("release-promote")
      promote.joinToString("\n") shouldContain "verify-tag"
      promote.filter { "git push" in it }.let { pushes ->
        pushes.size shouldBe 1
        pushes.single() shouldContain "\"HEAD:refs/heads/$(RELEASED_BRANCH)\""
        pushes.single() shouldNotContain Regex("""--force|\s-f\s""")
      }
    }
  }

  private fun workflows(): List<File> =
    WORKFLOWS.listFiles { file -> file.extension in setOf("yml", "yaml") }.orEmpty().sortedBy { it.name }

  // Each push and pull_request trigger in a workflow's on: block, with the branches it names (empty when none)
  private fun triggers(workflow: List<String>): Map<String, Set<String>> {
    val triggers: MutableMap<String, Set<String>> = mutableMapOf()
    var event = ""
    workflow.dropWhile { it != "on:" }.drop(1).takeWhile { it.startsWith(" ") }.forEach { line ->
      EVENT.matchEntire(line)?.let { match ->
        event = match.groupValues[1]
        if (event in BRANCH_EVENTS) triggers[event] = emptySet()
      }
      BRANCHES.matchEntire(line)?.let { match ->
        if (event in BRANCH_EVENTS) triggers[event] = match.groupValues[1].split(",").map { it.trim() }.toSet()
      }
    }
    return triggers
  }

  // A make target's recipe: its tab-indented lines, without the tabs
  private fun recipe(target: String): List<String> =
    ROOT
      .resolve("Makefile")
      .readLines()
      .dropWhile { !it.startsWith("$target:") }
      .drop(1)
      .takeWhile { it.startsWith("\t") }
      .map { it.trim() }

  private fun passesBaseBranch(
    script: String,
    base: String,
    head: String,
  ): Boolean {
    val process =
      ProcessBuilder("bash", "-e", "-c", script)
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .apply {
          environment()["BASE_REF"] = base
          environment()["HEAD_REF"] = head
        }.start()
    process.waitFor(SCRIPT_TIMEOUT_SECS, TimeUnit.SECONDS) shouldBe true
    return process.exitValue() == 0
  }

  companion object {
    private val ROOT = File("..")
    private val WORKFLOWS = ROOT.resolve(".github/workflows")
    private const val DEVELOP = "develop"
    private const val MASTER = "master"
    private val BOTH = setOf(DEVELOP, MASTER)
    private const val DEPENDENCY_SUBMISSION = "dependency-submission.yml"
    private const val ON_MASTER = "github.ref == 'refs/heads/master'"
    private const val CACHE_READ_ONLY =
      "cache-read-only: \${{ github.ref != 'refs/heads/develop' && github.ref != 'refs/heads/master' }}"
    private const val SCRIPT_TIMEOUT_SECS = 10L

    private val BRANCH_EVENTS = setOf("push", "pull_request", "pull_request_target")
    private val EVENT = Regex("""^ {2}([a-z_]+):.*""")
    private val BRANCHES = Regex("""^ {4}branches: \[(.*)]\s*""")
  }
}
