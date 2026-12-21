# Develop Branch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Pull requests go to `develop`, `master` holds the last release, and `make release` fast-forwards `master` as
its last step, without weakening the signed-commit check.

**Architecture:** A port of srcref's branch model (its `af5b265`, #101) to the workflows, Dependabot, and the
Makefile, plus two rule changes to `scripts/release-prs.sh`: accept pull requests merged into `develop` or `master`, and
skip commits the last release already holds. Two Kotest specs pin it: `BranchWorkflowTest` reads the workflow files and
the Makefile as text, and `ReleasePrsTest` runs the script against throwaway git repos.

**Tech Stack:** GitHub Actions YAML, GNU Make, bash, git 2.38+ with SSH signing, Kotlin with Kotest 6, Gradle 9.

**Spec:** `docs/superpowers/specs/2026-12-20-develop-branch-design.md`

## Global Constraints

- Work only in `/Users/pambrose/git/readingbat/readingbat-core/.claude/worktrees/develop-branch` (branch
  `hotfix/develop-branch`, from `origin/master` at `bb8322f`). The main checkout belongs to another session.
- `bin/` is a sparse-checkout exclusion. `bin/tailwindcss-v4` is a symlink to the main checkout's binary, with
  skip-worktree set and `sparse.expectFilesOutsideOfPatterns=true`, so git never reads the 76 MB file (reading it gets
  git killed here). Don't stage `bin/`, and don't undo the sparse checkout.
- **No commits until the maintainer says so** (user's CLAUDE.md). There are no per-task commit steps. Every commit is
  signed with the 1Password SSH key. Never use `--no-gpg-sign`.
- Workflows: every `uses:` pinned to a full SHA with its tag in a trailing comment, an explicit `permissions:` on each
  job, and `persist-credentials: false` on checkout. `make zizmor` stays clean.
- Write every workflow branch filter inline as `branches: [ develop, master ]` (or `[ master ]`), so
  `BranchWorkflowTest` can parse it.
- The setup-gradle cache line, copied exactly:
  `cache-read-only: ${{ github.ref != 'refs/heads/develop' && github.ref != 'refs/heads/master' }}`
- The master check, copied exactly: `github.ref == 'refs/heads/master'`
- Kotlin tests: Kotest `StringSpec()` with `init {}`, and collection literals (`[...]`) rather than `listOf(...)`.
- `readingbat-core`'s test task runs in `readingbat-core/`, so tests read root files as `../.github`, `../Makefile`, and
  `../scripts`.
- Run one Gradle build at a time in this checkout.

## Review Focus

1. **A hotfix release from `master`** (`make release RELEASE_BRANCH=master`): `release-prs` walks `master` and meets
   pull requests into `master` only, and should pass. Test: Task 2, case "a hotfix release from master should pass".
2. **A pull request retargeted from `master` to `develop`**: Base Branch must rerun on the `edited` event and pass.
   Test: Task 1's Base Branch case asserts the `types` line.
3. **A Dependabot security update**, which always opens against `master`, must fail Base Branch until retargeted.
   Test: Task 1's Base Branch cases include `dependabot/github_actions/...` into `master`.
4. **A merge-back squash-merged by mistake**: `develop` then lacks `master`'s commits, and `release-check` must refuse
   the release ("origin/master has commits HEAD lacks"). Test: Task 3 asserts `release-check`'s ancestor check.
5. **`master` moved after `release-check`** (a hotfix merged mid-release): `release-promote`'s push must be refused, not
   forced. Test: Task 3 asserts its single push line, with no `--force` or `-f`.

---

### Task 1: Workflows, Dependabot, and `BranchWorkflowTest`

**Files:**
- Create: `.github/workflows/base-branch.yml`
- Modify: `.github/workflows/test.yml:3-7,33-34`, `.github/workflows/tailwind-css.yml:3-7,38-39`,
  `.github/workflows/zizmor.yml:3-7`, `.github/workflows/docs.yml`, `.github/dependabot.yml`
- Modify: `readingbat-core/build.gradle.kts` (test task inputs)
- Test: `readingbat-core/src/test/kotlin/com/readingbat/ci/BranchWorkflowTest.kt`

**Interfaces:**
- Produces: `BranchWorkflowTest` with private helpers `workflows(): List<File>`,
  `triggers(workflow: List<String>): Map<String, Set<String>>`, `recipe(target: String): List<String>`, and
  `passesBaseBranch(script: String, base: String, head: String): Boolean`, plus companion constants `ROOT = File("..")`,
  `WORKFLOWS`, `DEVELOP`, `MASTER`, `BOTH`, `ON_MASTER`, `CACHE_READ_ONLY`. Port these from srcref's
  `src/test/kotlin/com/pambrose/srcref/ci/BranchWorkflowTest.kt` (read it with
  `git -C /Users/pambrose/git/srcref show origin/develop:src/test/kotlin/com/pambrose/srcref/ci/BranchWorkflowTest.kt`),
  with every path resolved against `ROOT`. `triggers()` trims each name inside `[ ... ]`. Task 3 adds a test that
  uses `recipe()`.

- [ ] **Step 1: Declare the root files as test inputs** in `readingbat-core/build.gradle.kts`, so a change to them
  reruns the tests instead of restoring them from the cache:

```kotlin
// BranchWorkflowTest and ReleasePrsTest read the workflows, dependabot.yml, the Makefile, and scripts/.
tasks.test {
  inputs.dir(rootProject.file(".github")).withPropertyName("githubConfig").withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(rootProject.file("Makefile")).withPropertyName("makefile").withPathSensitivity(PathSensitivity.NONE)
  inputs.dir(rootProject.file("scripts")).withPropertyName("scripts").withPathSensitivity(PathSensitivity.RELATIVE)
}
```

- [ ] **Step 2: Write the failing test.** These are srcref's five workflow cases, with readingbat-core's values:

```kotlin
"every workflow a push or pull request runs should run on develop and master" {
  // triggers as Triple(fileName, event, branches), from every .yml under WORKFLOWS
  triggers.map { (name, event, _) -> "$name $event" } shouldContainAll [
    "base-branch.yml pull_request", "dependency-submission.yml push", "docs.yml push",
    "tailwind-css.yml push", "tailwind-css.yml pull_request", "test.yml push", "test.yml pull_request",
    "zizmor.yml push", "zizmor.yml pull_request",
  ]
  // Dependency submission covers the last release only, so Dependabot alerts describe what consumers run.
  triggers.single { (name, event, _) -> name == "dependency-submission.yml" && event == "push" }.third shouldBe setOf(MASTER)
  triggers.filterNot { (name, _, on) -> name == "dependency-submission.yml" || on == BOTH }.shouldBeEmpty()
}

"the docs site should deploy from master alone" {
  val docs = WORKFLOWS.resolve("docs.yml").readText()
  val deploy = docs.substringAfter("\n  deploy:\n")
  deploy.lines().first() shouldBe "    if: $ON_MASTER"
  deploy shouldContain "group: pages"
  deploy shouldContain "uses: actions/deploy-pages@"
  docs.substringBefore("\njobs:") shouldNotContain "concurrency:"   // a develop build never waits on a deploy
  docs.substringBefore("\n  deploy:\n") shouldContain
    Regex("""- if: ${Regex.escape(ON_MASTER)}\n +uses: actions/upload-pages-artifact@""")
}

"every setup-gradle step should save its cache on develop and master" {
  // split on "uses: gradle/actions/setup-gradle@"; the third line after each is the cache line
  stepFiles shouldBe setOf("docs.yml", "tailwind-css.yml", "test.yml")
  stepsWithoutCacheLine.shouldBeEmpty()   // lines.take(3).last().trim() == CACHE_READ_ONLY
}

"every Dependabot update should go to develop" {
  updates.map { it.lines().first() } shouldBe ["github-actions"]
  updates.filterNot { "\n    target-branch: develop\n" in it }.shouldBeEmpty()
}

"the Base Branch check should let only a hotfix branch's pull request into master" {
  workflow shouldContain "types: [opened, reopened, synchronize, edited]"
  script shouldNotContain "\${{"
  // (base, head, passes)
  [
    Triple(DEVELOP, "add-a-page", true), Triple(DEVELOP, "hotfix/session-crash", true),
    Triple(MASTER, "hotfix/session-crash", true), Triple(MASTER, "add-a-page", false),
    Triple(MASTER, DEVELOP, false), Triple(MASTER, "dependabot/github_actions/github-actions-abc123", false),
    Triple(MASTER, "hotfix", false), Triple(MASTER, "fix/hotfix/session-crash", false),
  ].forEach { (base, head, passes) -> withClue("$head into $base") { passesBaseBranch(script, base, head) shouldBe passes } }
}
```

- [ ] **Step 3: Run the test to verify it fails**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.BranchWorkflowTest'`
Expected: FAIL. All five cases fail: there's no `develop` trigger, `deploy` has no `if:`, there's no cache line, there's
no `target-branch`, and `base-branch.yml` doesn't exist.

- [ ] **Step 4: Change the workflows and Dependabot** as the spec's Workflows and Dependabot sections describe:
  - **`base-branch.yml`**: copy srcref's (`git -C /Users/pambrose/git/srcref show origin/develop:.github/workflows/base-branch.yml`),
    changing only its comment so it describes readingbat-core: the docs site publishes from `master`, and
    `make release` fast-forwards it.
  - **`test.yml`, `tailwind-css.yml`, `zizmor.yml`**: `push` and `pull_request` both on `[ develop, master ]`, dropping
    `dev-*`. Add `with:` and the cache line to each setup-gradle step, with srcref's `tests.yml` comment on the one in
    `test.yml` and "Saves the cache on develop and master only; test.yml says why." on the others.
  - **`docs.yml`**:
    - `push` on `[ develop, master ]`, with srcref's comment above `on:`. Readers and the deploy order differ here:
      `make release-promote` pushes `master` after Maven Central has the version.
    - Move `concurrency` (`group: pages`, `cancel-in-progress: false`) into the `deploy` job.
    - Give `upload-pages-artifact` `- if: github.ref == 'refs/heads/master'`. Start `deploy` with that same `if:`,
      followed by `needs: build`.
    - Update the comment above `deploy`: `RELEASE_REQUIRED_JOBS` now names `docs.yml/build` (Task 3).
  - **`dependabot.yml`**: add `target-branch: develop` to the `github-actions` update, plus srcref's four-line header
    comment, with the retarget command `gh pr edit <number> --base develop`.

- [ ] **Step 5: Run the test to verify it passes**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.BranchWorkflowTest'`
Expected: PASS, 5 tests.

- [ ] **Step 6: Audit the workflows**

Run: `make zizmor`
Expected: no findings (exit 0).

### Task 2: `release-prs.sh` accepts both branches and skips what the last release holds

**Files:**
- Modify: `scripts/release-prs.sh` (header comment, usage, argument 3, the base check, the PR commit walk, the failure
  footer)
- Modify: `Makefile` (new `MERGE_BRANCHES`, the `release-prs` recipe)
- Test: `readingbat-core/src/test/kotlin/com/readingbat/ci/ReleasePrsTest.kt`

**Interfaces:**
- Produces: `scripts/release-prs.sh <maven-metadata.xml URL> <release commit> <pull request branches> [accepted pull requests]`.
  Argument 3 changes from one release branch to the branches a pull request may have merged into, space-separated
  (`"develop master"`). A first-parent commit whose pull request merged into none of them fails with the exact text
  `GitHub doesn't list it as merged into develop or master`: the branches joined by " or ".
- Produces: Makefile `MERGE_BRANCHES := develop master` (with a comment: the branches pull requests merge into, develop
  and master for a hotfix, whichever branch a release is cut from). The `release-prs` recipe passes `"$(MERGE_BRANCHES)"`
  as argument 3, replacing `"$(RELEASE_BRANCH)"`.

- [ ] **Step 1: Write the failing test**, `ReleasePrsTest`, with a private fixture class `ReleasePrsRepo` built fresh
  for each test in a temporary directory:
  - **Setup:**
    - a bare `origin.git` (`git init --bare -b master`) and a `work` repo (`git init -b master`) with `origin` added
    - an `ssh-keygen -q -t ed25519 -N "" -f key` key
    - `allowed_signers` holding `test@example.com namespaces="git" <key.pub contents>`
    - `work`'s local config: `user.name`/`user.email` (`test@example.com`), `commit.gpgsign false`,
      `tag.gpgSign false`, `gpg.format ssh`, `user.signingkey <abs path to key>`,
      `gpg.ssh.allowedSignersFile <abs path to allowed_signers>`
  - **Environment of every process** (fixture git calls and the script):
    - `GIT_CONFIG_GLOBAL=<empty temp file>`, `GIT_CONFIG_NOSYSTEM=1` and `HOME=<temp dir>`, so the machine's
      1Password signing config never applies
    - `PATH=<stub dir>:$PATH`
    - `FAKE_GH_PULLS=<pulls dir>`
  - **Stub `gh`** (written to the stub dir, mode 755), standing in for
    `gh api repos/{owner}/{repo}/commits/<sha>/pulls --jq <expr>`. It reads `<sha>` from `$2`. With no
    `$FAKE_GH_PULLS/<sha>.json` it prints `No commit found for SHA: <sha>` to stderr and exits 1. Otherwise it prints
    `jq -r "$4" "$FAKE_GH_PULLS/<sha>.json"`. Maven metadata needs no stub: the script's `curl` reads a `file://` URL.
  - **Methods:**
    - `commit(file: String, signed: Boolean = true): String` writes unique content and commits, with `-S` when
      signed, returning the sha.
    - `switch(branch: String, from: String? = null)`
    - `short(sha: String): String` returns `git rev-parse --short sha`, as the script prints it.
    - `squashMerge(prHead: String, into: String, number: Int, title: String, base: String = into): String` imitates a
      GitHub squash merge:
      - on `into`, `git merge --squash prHead`, then an unsigned commit `"$title (#$number)"`
      - push `prHead:refs/pull/$number/head`
      - write `<sha>.json` as
        `[{"number":N,"user":{"login":"pambrose"},"head":{"sha":prHead},"base":{"ref":base},"merged_at":"2026-12-20T12:00:00Z","title":title,"merge_commit_sha":sha}]`
      - return the new sha
    - `mergeCommit(prHead: String, into: String, number: Int, title: String): String` does the same with an unsigned
      `git merge --no-ff --no-edit prHead` on `into`, as GitHub's "Create a merge commit" does.
    - `maintainerMerge(other: String): String` makes a signed `git merge --no-ff -S -m "Merge master into develop" other`
      on the current branch.
    - `release(version: String, at: String)` does three things: a signed annotated `git tag -s version -m "Release
      version" at`, a push of the tag, and `maven-metadata.xml` written with `<release>version</release>`.
    - `releasePrs(head: String, accepted: String = ""): Pair<Int, String>` runs
      `bash <abs ../scripts/release-prs.sh> file://<metadata> head "develop master" accepted` in `work` with a 30 s
      timeout, returning the exit code and combined output.

  Cases, where `root` is a signed first commit on `master` released as `3.8.0`:

```kotlin
"a pull request merged into master before the switch should pass on develop" {
  // #1 squash-merged into master (title "Before the switch"); develop branched from it; #2 squash-merged into develop
  val (code, out) = repo.releasePrs(d1)
  code shouldBe 0
  out shouldContain Regex("""#1 +Before the switch \(pambrose\): signed""")
  out shouldContain Regex("""#2 +.*: signed""")
}

"an unsigned commit in a develop pull request should fail" {
  // as above, but #2's commit is unsigned
  code shouldNotBe 0
  out shouldContain "unsigned ${short(s2)}"
}

"a pull request merged into another branch should fail" {
  // #2 squash-merged onto develop, but GitHub lists its base as feature-x
  code shouldNotBe 0
  out shouldContain "GitHub doesn't list it as merged into develop or master"
}

"the merge-back of a released hotfix should pass" {
  // develop: #2 -> d1. master: hotfix #3 squash-merged -> m1, released as 3.8.1.
  // merge-master-into-develop from d1: maintainerMerge("master") -> b; mergeCommit(b, "develop", 4, ...) -> d2
  val (code, out) = repo.releasePrs(d2)
  code shouldBe 0
  out shouldContain Regex("""#4 +.*: signed""")
  out shouldNotContain "#3 "   // 3.8.1 already holds the hotfix
}

"the merge-back of an unreleased hotfix should fail until RELEASE_ACCEPT_PRS names it" {
  // same history, no 3.8.1 release: m1's GitHub-signed squash is new to this release
  repo.releasePrs(d2).let { (code, out) ->
    code shouldNotBe 0
    out shouldContain "#4"
    out shouldContain "unreleased hotfix"
  }
  repo.releasePrs(d2, accepted = "4").let { (code, out) ->
    code shouldBe 0
    out shouldContain Regex("""#4 +.*: accepted by RELEASE_ACCEPT_PRS""")
  }
}

"a hotfix release from master should pass" {
  // master: hotfix #3 squash-merged into master -> m1; release from m1 (Review Focus 1)
  val (code, out) = repo.releasePrs(m1)
  code shouldBe 0
  out shouldContain Regex("""#3 +.*: signed""")
}
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.ReleasePrsTest'`
Expected: FAIL. Every case that expects 0 fails, because the current script compares `base.ref` with
`"develop master"`. The failure cases miss their new message text (`develop or master`, `unsigned`, and `unreleased
hotfix`). If a case fails in setup instead (a git, ssh-keygen, or jq error), fix the fixture before going on.

- [ ] **Step 3: Change `scripts/release-prs.sh`**:
  - **Argument 3:** read it as `branches`, and accept a pull request when `base_ref` is one of them. Build the
    message's branch list with `${branches// / or }`.
  - **The commit walk:** change it to `git rev-list "$pr_head" --not "$parent" "$base"`.
  - **The failure footer:** add a line saying that a merge of `master` into `develop` that brings an unreleased hotfix
    needs `RELEASE_ACCEPT_PRS` too, read first (see Hotfixes in AGENTS.md).
  - **Header and usage:** rewrite them for both rules, keeping the existing explanation of why each kind of commit
    passes.
- [ ] **Step 4: Change the Makefile**: add `MERGE_BRANCHES`, and switch `release-prs`'s argument 3 to it.

- [ ] **Step 5: Run the test to verify it passes**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.ReleasePrsTest'`
Expected: PASS, 6 tests.

- [ ] **Step 6: Run the real check against GitHub**, which reads only, to confirm the new interface against this
  repo's real history:

Run: `scripts/release-prs.sh https://repo1.maven.org/maven2/com/readingbat/readingbat-core/maven-metadata.xml $(git rev-parse origin/master) "develop master"`
Expected: it lists the pull requests merged since 3.7.0 with their verdicts. Those from before signing began (#161)
show as NOT CONFIRMED, as they would before this change. None fails on its base.

### Task 3: The release flow fast-forwards `master`

**Files:**
- Modify: `Makefile` (the `RELEASE_BRANCH` block, `RELEASE_REQUIRED_JOBS` and its comment, `ci-docs`'s comment,
  `release-check`, `release` and its comment, `release-tag`, a new `release-promote`, a new `_require-final-version`, and
  `.PHONY` if the file lists targets there)
- Test: `readingbat-core/src/test/kotlin/com/readingbat/ci/BranchWorkflowTest.kt` (one new case)

**Interfaces:**
- Consumes: Task 1's `recipe(target)` helper and `ROOT`, and Task 2's `MERGE_BRANCHES`.
- Produces:
  - Makefile variables `RELEASE_BRANCH ?= develop`, `RELEASED_BRANCH := master`, and
    `VERIFY_SSH := -c gpg.ssh.program=ssh-keygen -c gpg.program=false -c gpg.openpgp.program=false -c gpg.x509.program=false`
    (the flags `release-tag` inlines today, now shared with `release-promote`)
  - targets `_require-final-version` (the pre-release `case` check, moved out of `release-check`, which now depends
    on it) and
    `release-promote: _require-final-version ## Fast-forward master to the release (make release runs it last)`

- [ ] **Step 1: Write the failing test**, added to `BranchWorkflowTest`:

```kotlin
"a release should be cut from develop and fast-forward master to it" {
  val makefile = ROOT.resolve("Makefile").readLines()
  makefile shouldContainInOrder ["RELEASE_BRANCH ?= develop", "RELEASED_BRANCH := master"]
  makefile shouldContain "MERGE_BRANCHES := develop master"
  recipe("release-check").joinToString("\n") shouldContain "git merge-base --is-ancestor origin/$(RELEASED_BRANCH) HEAD"
  recipe("release-prs").joinToString("\n") shouldContain "\"$(MERGE_BRANCHES)\""
  makefile.joinToString("\n").let { it shouldContain "docs.yml/build"; it shouldNotContain "docs.yml/deploy" }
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
```

- [ ] **Step 2: Run the test to verify it fails**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.BranchWorkflowTest'`
Expected: FAIL in the new case: the Makefile still says `RELEASE_BRANCH ?= master`.

- [ ] **Step 3: Change the Makefile** as the spec's Makefile section describes:
  - **Branch variables:** `RELEASE_BRANCH ?= develop` and `RELEASED_BRANCH := master`, with srcref's two comments.
  - **`release-check`:** fetch `$(sort $(RELEASE_BRANCH) $(RELEASED_BRANCH))` and add srcref's ancestor check. Its
    error ends with "merge it into $(RELEASE_BRANCH) first (see Hotfixes in AGENTS.md)".
  - **`RELEASE_REQUIRED_JOBS`:** `docs.yml/build` instead of `docs.yml/deploy`. Its comment says the site's build must
    pass for the release commit, and that `release-promote`'s push deploys it.
  - **`release`:** append `$(MAKE) release-promote` after `$(MAKE) release-tag`. Its closing message says `master` now
    holds the release, which deploys the docs site. When `$(RELEASE_BRANCH)` is `$(RELEASED_BRANCH)`, it adds the step
    "merge master into develop, through a branch of develop (see Hotfixes in AGENTS.md)". Its comment drops "A push to
    master has already deployed the docs site".
  - **`release-promote`:**
    - fetch both branches
    - require `git merge-base --is-ancestor HEAD origin/$(RELEASE_BRANCH)`
    - require `refs/tags/$(VERSION)^{commit}` to be HEAD ("HEAD isn't tagged $(VERSION); make release-tag tags it")
    - require `git $(VERIFY_SSH) verify-tag "$(VERSION)"` to succeed
    - then `git push --quiet origin "HEAD:refs/heads/$(RELEASED_BRANCH)"`, never forced, printing
      "Fast-forwarded $(RELEASED_BRANCH) to <short sha>, the $(VERSION) release"
  - **`release-tag`:** use `$(VERIFY_SSH)`.
  - **`ci-docs`'s comment:** "docs.yml builds the site on pushes to develop and master and deploys it from master alone."

- [ ] **Step 4: Run the test to verify it passes**

Run: `./gradlew :readingbat-core:test --tests 'com.readingbat.ci.BranchWorkflowTest'`
Expected: PASS, 6 tests.

- [ ] **Step 5: Check the targets parse and refuse correctly** without publishing anything:

Run: `make help | grep -E 'release-promote|release-check'` and then
`make -n release | grep -E 'release-(check|tag|promote)|publish-maven-central'`
Expected: `release-promote` appears in help. The dry run lists `release-check`, `publish-maven-central`,
`release-tag`, and `release-promote` in that order.

Run: `make release-promote VERSION=0.0.1-SNAPSHOT`
Expected: fails on the pre-release check, and pushes nothing.

### Task 4: Documentation

**Files:**
- Modify: `AGENTS.md`, `README.md:189-196`, `.github/CONTRIBUTING.md:66`, `llms.txt:91`, `CHANGELOG.md` (`[Unreleased]`)

**Interfaces:**
- Consumes: the names from Tasks 1–3: `base-branch`, `release-promote`, `RELEASED_BRANCH`, `MERGE_BRANCHES`,
  `docs.yml/build`, and the script's argument 3.

- [ ] **Step 1: AGENTS.md**, as the spec's Documentation section lists:
  - **New sections:** add `### Branches` and `#### Hotfixes` before `### Signed commits`, adapted from srcref's
    (`git -C /Users/pambrose/git/srcref show origin/develop:AGENTS.md`).
    - Branches states the real protection: `develop` requires `test` and `GitGuardian Security Checks` and applies to
      admins; `master` adds `base-branch` and doesn't apply to admins.
    - Hotfixes ends with the `release-prs` rule for merge-backs.
  - **Existing text:**
    - the release paragraph
    - Signed commits ("each commit on the release branch", "merged into develop or master", and commits the last
      release holds)
    - the HEAD paragraph's `git diff <last release>..origin/develop` and its manual command, which ends
      `$(git rev-parse origin/develop) "develop master"`
    - the `make ci` bullet
    - the 429 note
    - the CodeQL note
- [ ] **Step 2: The other files**:
  - **README:** the release paragraph says `develop`, and that `make release` fast-forwards `master` last.
  - **CONTRIBUTING:** open PRs against `develop`, and see Hotfixes in AGENTS.md.
  - **llms.txt:** its `ci-docs` wording.
  - **CHANGELOG:** a `### Changed` entry that follows the file's bold-lead style, with no trailing period.
- [ ] **Step 3: Check nothing still sends pull requests to master**

Run: `git grep -n -w master -- AGENTS.md README.md .github/CONTRIBUTING.md llms.txt Makefile scripts .github/workflows`
Expected: every hit is deliberate:
- `master` as the released branch, or a hotfix's target
- the README's badges
- the Codecov OIDC note
- `dependency-submission.yml`

None tells a contributor to open a pull request against `master`.

### Task 5: Verify the whole branch

- [ ] **Step 1: Lint**

Run: `make lint`
Expected: exit 0, with kotlinter and detekt clean on both new specs.

- [ ] **Step 2: Build and full test suite**

Run: `make ci-build`
Expected: BUILD SUCCESSFUL. The test count is 409 plus the 12 new tests, 0 failures, and only `PlaywrightAuthTest`'s
skips. `:readingbat-core:test` must actually run, not come from the cache. Check that it isn't `FROM-CACHE` in the
output.

- [ ] **Step 3: Workflow audit and docs build**

Run: `make zizmor && make ci-docs`
Expected: both exit 0.

- [ ] **Step 4: Review the diff, then stop for the maintainer**

Run: `git status --short -- . ':!bin' && git diff --stat`
Expected: only the files this plan names, plus the spec and the plan, and nothing under `bin/`. Report the results, and
wait for the maintainer's word to commit, push, and open the pull request from `hotfix/develop-branch` into `master`.

### Task 6: Rollout, after the pull request merges, each step with the maintainer's go-ahead

- [ ] **Step 1: Create `develop`** at the squash-merge commit: `git push origin <merge sha>:refs/heads/develop`.
- [ ] **Step 2: Protect `develop`** with `master`'s current settings (checked 2026-12-20):

```bash
gh api -X PUT repos/readingbat/readingbat-core/branches/develop/protection --input - <<'EOF'
{"required_status_checks": {"strict": true, "checks": [{"context": "test", "app_id": 15368},
  {"context": "GitGuardian Security Checks", "app_id": 46505}]},
 "enforce_admins": true,
 "required_pull_request_reviews": {"required_approving_review_count": 0, "dismiss_stale_reviews": false,
  "require_code_owner_reviews": false, "require_last_push_approval": false},
 "restrictions": null, "allow_force_pushes": false, "allow_deletions": false}
EOF
```

- [ ] **Step 3: Update `master`**: add the check with
  `gh api -X POST repos/readingbat/readingbat-core/branches/master/protection/required_status_checks/contexts -f 'contexts[]=base-branch'`,
  and stop applying the rules to admins with
  `gh api -X DELETE repos/readingbat/readingbat-core/branches/master/protection/enforce_admins`.
- [ ] **Step 4: Confirm** by reading both protections back. `develop` should show `test` and `GitGuardian Security
  Checks`, strict, applying to admins. `master` should show those two plus `base-branch`, not applying to admins.
- [ ] **Step 5: Clean up**: delete the local `hotfix/develop-branch` branch and remove this worktree. Tell the other
  session that new work branches from `origin/develop`.
