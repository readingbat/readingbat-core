# Work on develop; master holds the last release

Design, 2026-12-20. Ports the branch model srcref adopted in #101 (and tightened in #104), which itself follows
prometheus-proxy, to readingbat-core.

## Intent

Pull requests go to a new `develop` branch. `master` stays the default branch and holds the last release: GitHub shows
visitors its README, the docs site deploys from it, and Dependabot alerts read its dependency graph. Today every merge
to `master` deploys the docs site at once, so the site and the README describe work Maven Central doesn't have yet, and
a release's notes go live before the release is published. After this change `master` moves only two ways:

- `make release` fast-forwards it to the release commit on `develop` (a new `make release-promote`, never forced), as
  the release's last step.
- A `hotfix/` branch's pull request merges into it, for a fix the last release can't wait for.

## Goals

- Pull requests go to `develop`. A new Base Branch check fails a pull request into `master` unless its branch is a
  `hotfix/` one.
- Releases are cut from `develop`. A hotfix release is cut from `master` with `RELEASE_BRANCH=master`, and `master` is
  then merged back into `develop`.
- The signed-commit check (`make release-prs`) keeps its guarantee: everything a release publishes for the first time
  traces to the maintainer's key, a Dependabot pull request listed for reading, or a pull request the maintainer
  accepted by number. That has to hold across the switch itself and across a hotfix's merge-back.
- The docs site deploys from `master` alone, so it changes only when a release (or a hotfix) lands there.
- CI runs on pushes to both branches and on pull requests into either, and Gradle's cache is saved on both.
- Tests pin all of it, so a later edit to a workflow or the Makefile can't quietly undo it.

## Non-goals

- Changing the default branch. It stays `master`, as in srcref and prometheus-proxy.
- The content repos (readingbat-java-content and the rest) and readingbat-site. They keep their own branch setup.
- Re-enabling CodeQL, or any other change to what CI checks.
- Changing how pull requests merge. They are still squash-merged, apart from a hotfix's merge-back, which needs a merge
  commit.

## Anti-goals

- A release that publishes a change `release-prs` hasn't traced. The relaxations below may only skip commits that are
  already published.
- `master` and `develop` histories drifting apart: squashing, merging or rebasing `develop` into `master`, or
  force-pushing either.
- A release from `develop` whose docs site tells readers about a version Maven Central doesn't have yet. A hotfix
  release keeps that window, as in srcref: its release notes reach `master`, and so the live site, when the hotfix
  pull request merges, before `make release RELEASE_BRANCH=master` publishes it. Today every release has that window.

## Constraints

- Workflows follow AGENTS.md's rules: every `uses:` pinned to a full SHA with its tag in a comment, an explicit
  `permissions:` block on each job, and `persist-credentials: false` on checkout. `make zizmor` must stay clean.
- `RELEASE_REQUIRED_JOBS` names CI jobs as `workflow/job`. A job it names must exist and pass on the release commit.
- `scripts/release-prs.sh` runs from HEAD, and AGENTS.md documents running it by hand. No release holds the script yet
  (it arrived after 3.7.0), so its arguments can change now, but AGENTS.md's manual command must match.
- Commits are signed with the 1Password SSH key. Never `--no-gpg-sign`.
- `readingbat-core`'s test task runs with `readingbat-core/` as its working directory, so a test reads root files as
  `../.github`, `../Makefile`, and `../scripts`.
- Kotlin tests use Kotest `StringSpec()` with an `init {}` block, and project sources use collection literals.
- The main checkout belongs to another session. All of this work happens in the `hotfix/develop-branch` worktree.

## Approaches

Most of the design is srcref's, unchanged in substance. The one part srcref and prometheus-proxy never faced is the
signed-commit check: neither repo has one. `release-prs.sh` breaks under `develop` in two places:

1. **The switch itself.** It requires every pull request on the release branch's first-parent history to have been
   merged into that branch. The first release from `develop` walks back to 3.7.0 and meets every pull request merged
   into `master` before the switch (#158 to this one), so it would call all of them altered.
2. **A hotfix's merge-back.** Merging `master` into `develop` brings in `master`'s squash commits, which GitHub signed,
   not the maintainer, so the merge-back pull request would fail as unsigned.

Both approaches considered fix (1) the same way: accept a pull request merged into either `develop` or `master`. They
differ on (2):

- **A. Check `master`'s commits as pull requests into `master`.** The script also walks `master`'s first-parent commits
  since the last release, checks each as a pull request merged into `master`, and lets a merge-back's commits pass when
  they are among them. Fully automatic, and lists hotfix pull requests in the release. About 30 more lines of script.
- **B. Skip commits the last release already holds.** A pull request's own commits are counted without any commit
  reachable from the last release's commit. A hotfix that shipped as a patch release then merges back and passes with no
  help. An unreleased hotfix, such as a docs-only fix, still fails until `RELEASE_ACCEPT_PRS` names its merge-back pull
  request, whose diff is small and is read first.
- (Ruled out) **srcref's `_review-release` alone**, a listing of every commit since the last tag to eyeball. It would
  replace signature checking with a prompt, which is what the signed-commit work set out to stop relying on.

**The maintainer picked B.** The usual hotfix ships as a patch release, which B handles automatically, and B is the
smaller change. It also matches srcref's review, which treats what the last release holds as already vetted. Skipping
those commits can't widen what a release publishes, as long as only the pull request that brings the whole last
release skips them (Design, point 2): they went out in that release, whose signed tag the script already verifies.

## Design

### Branches

- `develop` is created from `master` at this change's merge commit, right after it merges.
- `master` stays the default branch and moves only by `make release-promote` or a `hotfix/` pull request.
- This change's own pull request goes to `master` from `hotfix/develop-branch`, so it passes the Base Branch check it
  adds, as srcref #101 did from a branch of the same name.

### Workflows

| Workflow | Change |
|---|---|
| `base-branch.yml` (new) | srcref's: on `pull_request` into `develop` or `master`, types `opened, reopened, synchronize, edited`, `permissions: {}`. Fails a pull request into `master` unless its head branch starts with `hotfix/`. Branch names come from the environment (`BASE_REF`, `HEAD_REF`), never `${{ }}` in the script. Its error says how to retarget: `gh pr edit <number> --base develop`. |
| `test.yml` | `push` and `pull_request` on `[ develop, master ]`. setup-gradle gets `cache-read-only: ${{ github.ref != 'refs/heads/develop' && github.ref != 'refs/heads/master' }}`, with srcref's comment saying why. |
| `tailwind-css.yml` | Same triggers and same `cache-read-only`. |
| `zizmor.yml` | Same triggers. The weekly schedule is unchanged and runs on `master`. |
| `docs.yml` | `push` on `[ develop, master ]`. The `build` job runs on both, with the same `cache-read-only`. `upload-pages-artifact` runs only on `master`, and the `deploy` job gets `if: github.ref == 'refs/heads/master'`. The `pages` concurrency group moves from the workflow to the `deploy` job, so a build on `develop` never waits behind a deploy. |
| `dependency-submission.yml` | Unchanged: it runs on `master` only, so Dependabot alerts cover the last release, which is what consumers run. |

The `dev-*` push triggers go. No such branch exists on GitHub, and `develop` replaces them.

### Dependabot

Its one update (`github-actions`) gets `target-branch: develop`. A header comment, as in srcref, says that Dependabot
reads this file from `master`, so the change takes effect once this merges, and that security updates ignore
`target-branch` and open against `master`, where the Base Branch check fails them until they are retargeted.

### Makefile

- `RELEASE_BRANCH ?= develop`, and a new `RELEASED_BRANCH := master`, with srcref's comments.
- `release-check` fetches both branches, still requires HEAD to be `origin/$(RELEASE_BRANCH)`, and adds srcref's check
  that `origin/$(RELEASED_BRANCH)` is an ancestor of HEAD, failing with "merge it into develop first (see Hotfixes)".
- `RELEASE_REQUIRED_JOBS` swaps `docs.yml/deploy` for `docs.yml/build`, since `deploy` is skipped on `develop`. Its
  comment changes to say the site is built for the release commit and deployed by `release-promote`'s push.
- `release` runs `release-promote` after `release-tag`. Order: `release-check`, `ci-build`, `_confirm-release`,
  `publish-maven-central`, `release-tag`, `release-promote`. `master` moves last because its push deploys the docs
  site, and by then Maven Central has the version and its tag exists. Its closing message adds, for a release from
  `master`, the step to merge `master` back into `develop` (see Hotfixes).
- New `release-promote` target (`## Fast-forward master to the release (make release runs it last)`). It fails unless:
  - VERSION is final
  - HEAD carries VERSION's tag, and the tag verifies against `allowed_signers` (the same flags `release-tag` uses), so
    it can't move `master` to anything but a published release
  - HEAD is on `origin/$(RELEASE_BRANCH)`

  It then pushes `HEAD:refs/heads/$(RELEASED_BRANCH)`, never forced, so it fails rather than drop a commit the release
  lacks. On a hotfix release from `master` it has nothing to push.
- `release-prs` passes the script the branches pull requests merge into, `develop master`, whichever branch the release
  is cut from (see below).
- Comments and help text that say `master` where they now mean the release branch are updated. That includes
  `ci-docs` ("docs.yml builds on pushes to develop and master and deploys from master") and `release`'s comment ("A
  push to master has already deployed the docs site").

### `scripts/release-prs.sh` (approach B)

1. **Either branch as a pull request's base.** A first-parent commit passes the base check when GitHub lists its pull
   request as merged into the release branch or the released branch (`develop` or `master`). Every other check is
   unchanged: the pull request's head on GitHub, the commit holding its changes and nothing else, and every commit in it
   signed, an "Update branch" merge, or Dependabot's. That covers the pre-switch pull requests, and a release from
   `master`, whose history holds pull requests into both.
2. **Skip what the last release holds, in the pull request that brings it.** The walk over a pull request's commits
   becomes `git rev-list "$pr_head" --not "$parent" "$base"` when the first-parent commit has `$base`, the last
   release's commit, in its history, and stays `git rev-list "$pr_head" --not "$parent"` otherwise. The script has
   already verified `$base`'s tag. For an ordinary pull request this changes nothing, since `$parent` already holds
   `$base`. It matters only when the last release was a hotfix release from `master`, which `develop` gets through the
   merge-back. The final review found that skipping `$base` in every pull request let one that brings only part of the
   release publish a change no release holds, against the first anti-goal: its head could be a hotfix whose revert by a
   later hotfix the release also holds. The narrowing closes that. Its cost: when two hotfix releases ship between
   releases from `develop`, the first one's merge-back brings only part of the last release, so it needs
   `RELEASE_ACCEPT_PRS`.
3. **The merge-back pull request.** It is merged with a merge commit (`gh pr merge --merge`), which the existing
   merge-commit handling already accepts (second parent = the pull request's head, tree = merge of the two). Its
   commits are the maintainer's local merge, signed because `commit.gpgsign` is on, plus `master`'s hotfix commits,
   which point 2 skips once the hotfix is released. For an unreleased hotfix the run fails. Its message lists each
   unsigned commit with its author and the pull request whose merge made it, and says, for that pull request alone,
   that a merge-back of an unreleased hotfix needs `RELEASE_ACCEPT_PRS` with its number once the hotfix is read.
4. The header comment describes both rules. The usage line and AGENTS.md's manual command name the new argument.

The script finds each commit's pull request with `gh api repos/{owner}/{repo}/commits/<sha>/pulls`. GitHub's endpoint
description says that for a commit off the default branch it returns only open pull requests, which would break every
release from `develop`. It doesn't behave that way. On 2026-12-20 it returned the merged pull request, with base
`develop`, for each of srcref's #102, #103, and #104, whose commits are on srcref's `develop` but not its `master`. The
lookup stays as it is.

### Tests

Both specs go under `readingbat-core/src/test/kotlin/com/readingbat/ci/`. `readingbat-core`'s test task declares the
root `.github` directory, `Makefile`, and `scripts` directory as inputs, so a change to them reruns the tests instead of
coming from Gradle's cache.

- **`BranchWorkflowTest`**, adapted from srcref's. It pins:
  - every `push` and `pull_request` trigger runs on `develop` and `master`, except `dependency-submission.yml`, pinned
    to `master` alone
  - the docs site deploys only from `master`
  - every setup-gradle step saves its cache on both branches
  - every Dependabot update targets `develop`
  - the Base Branch script, run through bash with the same cases as srcref's: only a `hotfix/` branch may go to
    `master`, and the branch names come from the environment
  - the Makefile's `RELEASE_BRANCH ?= develop` and `RELEASED_BRANCH := master`, `release-check`'s ancestor check,
    `release`'s last three steps (`publish-maven-central`, `release-tag`, `release-promote`), `release-promote`'s
    unforced push and its tag check, and `RELEASE_REQUIRED_JOBS` naming `docs.yml/build`
- **`ReleasePrsTest`** (my call; the largest piece, and the one to cut if it isn't wanted). It runs
  `scripts/release-prs.sh` against a throwaway setup:
  - a bare `origin` and a clone
  - a temporary SSH key and `allowed_signers` file, set in the clone's own git config
  - commits signed with that key
  - `refs/pull/<n>/head` refs and the release tag pushed to `origin`
  - stub `gh` and `curl` early on `PATH`, answering the pull-request lookups and the Maven metadata

  Cases:
  - a pull request merged into `master` before the switch, on `develop`'s history, passes
  - a merge-back of a released hotfix passes
  - a merge-back of an unreleased hotfix fails, naming the merge-back pull request, and passes once
    `RELEASE_ACCEPT_PRS` names it
  - an unsigned commit in a `develop` pull request still fails
  - a pull request merged into some other branch still fails

  The script needs git 2.38 or later (`merge-tree --write-tree`) and an `ssh-keygen` with `-Y`, both present on macOS
  and `ubuntu-latest`.

### Documentation

- **AGENTS.md**:
  - A new **Branches** section, adapted from srcref's, covering where pull requests go, how `master` moves, both
    branches' protection, and Dependabot's security updates.
  - A **Hotfixes** subsection with srcref's three steps, plus a line on `release-prs`: a released hotfix's merge-back
    passes by itself, and an unreleased one needs `RELEASE_ACCEPT_PRS`.
  - The release paragraph: merged to `develop`, a clean checkout of `origin/develop` whose history holds
    `origin/master`, `release-promote` last, and the docs deploying then.
  - Signed commits: "each commit on the release branch", a pull request "merged into develop or master", and the rule
    for commits the last release holds.
  - The "check runs from HEAD" paragraph: `origin/develop` in the `git diff`, and the manual command's new argument.
  - The `make ci` bullet: `ci-docs` builds in CI on every push to `develop`.
  - The 429 note: setup-gradle now saves its cache on `develop` and `master`.
  - The CodeQL note: a failed analysis on the release branch blocks `release-check`.
- **README.md**: the release paragraph says `develop`, and that `make release` moves `master` last.
- **.github/CONTRIBUTING.md**: open pull requests against `develop`, and see AGENTS.md for hotfixes.
- **llms.txt**: its `make ci` line, as in AGENTS.md.
- **CHANGELOG.md**: a `### Changed` entry under `[Unreleased]`.
- This document, committed with the change.

Left alone: the README's badges, which read `master` on purpose, since they describe the last release. Also the Codecov
OIDC note ("a cloud role ... must accept only master's"), which still holds, since a role meant for releases should
trust only `master`. And `ContentDsl`'s `branchName = "master"`, which names a content repo's branch, not this repo's.

### Rollout

Each step changes GitHub, so each one waits for the maintainer's go-ahead:

1. Open the pull request from `hotfix/develop-branch` into `master`, and squash-merge it once CI is green.
2. Push `develop` at the merge commit: `git push origin <merge commit>:refs/heads/develop`.
3. Protect `develop`:
   - require a pull request before merging
   - require the `test` and `GitGuardian Security Checks` checks, strict
   - apply the rules to admins too
   - allow no force pushes or deletions
4. Update `master`'s protection:
   - add the `base-branch` check
   - stop applying the rules to admins, so `make release-promote` can push the release to it, as in srcref and
     prometheus-proxy
5. Nothing to change for the merge-back's merge commit: the repository already allows merge commits
   (`allow_merge_commit: true`), alongside squash merges.
6. Open pull requests are retargeted with `gh pr edit <number> --base develop`. None are open now, but the other
   session working in the main checkout should branch from `origin/develop` from then on.

### What the first release after the switch looks like

The last release is 3.7.0, so `release-prs` walks `develop` from there. It meets the pre-switch pull requests into
`master` (#158 onward), which rule 1 now accepts. Those merged before signing began (#161) still need
`RELEASE_ACCEPT_PRS`, exactly as they would today. `master` is still at this change's merge commit, an ancestor of
`develop`, so `release-check`'s fast-forward check passes.

## Left to the builder

- The argument form that passes the released branch to `release-prs.sh`, as long as the Makefile and AGENTS.md's
  manual command agree.
- The wording of comments, messages, and docs.
- How `ReleasePrsTest` builds its fixtures, and how `BranchWorkflowTest` parses the YAML (srcref's line-based parsing
  is fine).
- Whether `release-promote` also prints the Maven Central URL it was promoted for.

## Calls made without asking

- Drop the `dev-*` push triggers.
- Keep `dependency-submission.yml` on `master` only.
- `develop`'s protection requires GitGuardian as well as `test`, as `master`'s does today, where srcref's requires only
  `test`.
- `release-promote` requires VERSION's tag to be on HEAD and to verify, as prometheus-proxy's requires the tag; srcref's
  accepts a missing tag.
- Move the docs workflow's `pages` concurrency group to the deploy job.
- Add `ReleasePrsTest`.
- Keep srcref's hotfix flow, including its window: a hotfix release's notes go live on the docs site when its pull
  request merges into `master`, before `make release` publishes it, and a docs-only hotfix goes live as soon as it
  merges. Closing that window would need the deploy to follow the tag push or a run `release-promote` starts.
- Put this document in `docs/superpowers/specs/`, as prometheus-proxy does.
