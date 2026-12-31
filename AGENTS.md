# AGENTS.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Development Commands

### Build and Test

- List Makefile targets: `make help` (self-documenting index — every target with a `## description` annotation)
- Run what GitHub CI runs: `make ci` — `ci-css` (Tailwind CSS freshness, macOS arm64 only), `ci-build`
  (`./gradlew build koverXmlReport`), `zizmor`, and `ci-docs` (KDocs and the docs site, which CI builds only after a
  merge, on `develop` or `master`, and deploys from `master` alone). `make -k ci` keeps going past a failure. Run one
  build at a time per checkout: a second build rewrites `readingbat-core`'s jar under the first one's tests, and Flyway
  then fails every database test with `ZipFile invalid LOC header` while reading the migrations.
- Dependency updates: `make versions` lists only what is behind (plus anything it could not check, and a pending Gradle
  update); `make versions-all` prints the versions plugin's full report. Both run the root `:dependencyUpdates`, which
  already checks every module — the unqualified `dependencyUpdates` prints the same report once per project.
- Security advisories: `make advisories` checks the libraries both modules ship, those they pull in included, and needs
  `gh` logged in (see Code Quality)

Gradle 9.9.4 with `org.gradle.parallel=true` and `org.gradle.configuration-cache=true` enabled by default. The version
catalog (`gradle/libs.versions.toml`) is the single source of truth for plugin, dependency, **and toolchain** versions —
the `gradle-wrapper` and `jvm` keys are read by `build.gradle.kts` (via `libs.versions.jvm`) and by the Makefile (the
`upgrade-wrapper` target derives `GRADLE_VERSION` from the `gradle-wrapper` key in the catalog). The README's version
badges read the `kotlin`, `jvm`, `ktor`, and `gradle-wrapper` keys from master, so renaming one breaks its badge. Project
version comes from `gradle.properties` (`-PoverrideVersion=...` overrides on the CLI).

### Code Quality

- Lint: `make lint` (runs `lintKotlinMain`, `lintKotlinTest`, and `detekt` in a single Gradle invocation)
- Format: `./gradlew formatKotlinMain formatKotlinTest`
- Kotlinter enforces ktlint code style — run format before committing
- Detekt static analysis via the `dev.detekt` 2.0 alpha plugin; config in `config/detekt/detekt.yml`, run standalone with `make detekt` or refresh the baseline with `make detekt-baseline`
- **Workflows are audited by zizmor** — `make zizmor` locally, and `.github/workflows/zizmor.yml` in CI, which uploads
  findings to code scanning instead of failing the job. Pin every `uses:` to a full commit SHA with the tag in a trailing
  comment, give each job an explicit `permissions:` block, and set `persist-credentials: false` on `actions/checkout`.
  Dependabot (`.github/dependabot.yml`) bumps those SHAs and their tag comments weekly, after a 7-day cooldown.
- **`make advisories` checks what the modules ship against security advisories.** The root project applies the
  `com.pambrose.advisories` Gradle plugin, which reads GitHub's advisory database and the advisories in each library's
  own repository, which the database, and so Dependabot, can lack. It fails when one applies, except for a low or medium
  one with no fixed version, which it only lists. `make release` runs it after `release-check`, and `advisories.yml`
  runs it weekly on `master`; to check `develop`, use `gh workflow run advisories.yml --ref develop`. No pull request or
  push runs it, since a new advisory would fail them all. Raise a library that another one brings in where it comes in,
  as `readingbat-core` does Jackson with its BOM and `readingbat-kotest` does ClassGraph with a constraint. The root
  project's `advisories { }` block can `ignore("<advisory ID>", "<reason>")` one that doesn't apply, or name the
  `repository` of a library the plugin doesn't know.
- **A wide job matrix hits Maven Central's rate limit.** The #127 probe started 60 Gradle jobs at once, and Maven
  Central answered 4 of them with HTTP 429 while they resolved build plugins, before any test ran. `setup-gradle` only
  reads its cache on branches other than `develop` and `master`, so every job on a branch downloads whatever the cache
  it restores lacks. Set `strategy.max-parallel` on a matrix that wide, and count a job that fails dependency
  resolution as a lost run, not a result.
- **CodeQL runs as code scanning's default setup** — a repository setting, not a workflow. Do not add a CodeQL
  workflow: GitHub rejects analyses from an advanced setup while default setup is enabled.
  **It is off until CodeQL supports Kotlin 2.5.** CodeQL's build fails on 2.5.0 ("CodeQL currently supports versions
  below 2.4.30"), and a failed analysis on the release commit would block `make release-check`, so default setup was
  set to `not-configured` on 2026-12-02. Once a CodeQL release supports 2.5, turn it back on with its old languages:
  `gh api -X PATCH repos/readingbat/readingbat-core/code-scanning/default-setup -f state=configured -f
  query_suite=default -f 'languages[]=actions' -f 'languages[]=java-kotlin' -f 'languages[]=python'`, then delete this
  note.

### Kotlin Conventions

- **Collection literals** (`[...]`) are enabled via the `-Xcollection-literals` compiler flag (set in `configureKotlin()`
  in the root `build.gradle.kts`). Prefer literal syntax over the factory functions in project sources: `emptyList()` →
  `[]`, `listOf(...)` → `[...]`, and `mutableListOf(...)` → `[...]` **with an explicit `MutableList<T>` type on the
  declaration** so mutability is not inferred away (e.g. `val xs: MutableList<String> = []`). Leave a call untouched when
  the element type can't be inferred from context (e.g. a Kotest `Any?`-typed `shouldBe` argument) — the compiler is the
  authority. **Content DSL files and challenge source files (`testcontent/`) are exempt:** the flag applies to project
  sources only, not the JSR-223 script engine that evaluates both at runtime, so they must keep using
  `listOf()`/`mutableListOf()`, even though a literal in a challenge file compiles.

### Coverage

- Aggregated at the root project across `readingbat-core` and `readingbat-kotest`
- Codecov configuration in `codecov.yml` defines `server` / `dsl` / `pages` / `common` components for per-area visibility
- **Uploads sign in with OIDC (`use_oidc: true`), not a stored token.** Don't bring back `CODECOV_TOKEN`: `test.yml` runs
  the branch's own Gradle build before the upload step, so any secret in that job is readable by branch code. The job
  mints OIDC tokens on every branch, so a cloud role that trusts this repo's tokens must accept only `master`'s

### Database

- Migration SQL lives in `readingbat-core/src/main/resources/db/migration/`. `make dbmigrate`, `dbinfo`, `dbvalidate`,
  and `dbclean` run Flyway's Gradle plugin on the database that `make run` would use (`configureMigrations()` in the
  root `build.gradle.kts`). The plugin finds the JDBC driver and Flyway's PostgreSQL support only on the root
  `buildscript` classpath. The server never applies migrations itself.
- `make db-start` starts PostgreSQL 18 in a `readingbat` container on `localhost:5432`, with its data in
  `~/docker/volumes/readingbat-18`, and creates and migrates its database. `make db-reset` drops that database and
  creates it again, and `make db-stop` stops the container. **`db-start` names its database with `-Dflyway.url` on
  Gradle's command line; keep it that way.** Anything weaker, such as `-P`, loses to `FLYWAY_URL`, and without it the
  migrations go to whatever `DBMS_URL` names in `secrets/secrets.env`, which can be production's.
- **`flywayClean` runs only on `localhost:5432`, and not while any Flyway setting comes from outside the build**
  (`FLYWAY_*`, `flyway.*`), since those win over the build's own and can name another database.
- Running the server requires PostgreSQL locally (`make db-start`). The tests do not: `TestDatabase` starts
  a PostgreSQL 17 container through Testcontainers 2.x, so they need only a running Docker daemon — no Docker API pin,
  Ryuk left on, and no database service in CI. `docs/TEST_CONTAINERS_DOCKER_SETUP.md` covers troubleshooting.
- **The JDBC driver is the PostgreSQL driver (`org.postgresql.Driver`, `jdbc:postgresql:` URLs).** 3.6.0 dropped
  pgjdbc-ng because its final release bundles a Netty 4.1.63 with CVEs it will never fix, so do not bring it back.
  `DbmsSettings.requireSupportedDbmsSettings` stops startup on pgjdbc-ng's driver class, a `jdbc:pgsql:` URL, or a
  leftover `ssl.mode` parameter. The PostgreSQL driver ignores parameters it does not know, so an unconverted
  `ssl.mode=Require` would silently drop TLS. Old settings fail instead of being translated for the same reason.

### Secrets

Secrets are loaded from `secrets/secrets.env` (not committed). The root `build.gradle.kts` exposes a `SecretsEnvSource`
`ValueSource` (registered via `configureSecrets()`) and wires the resulting map as a task input on every `JavaExec` and
`Test` task. Edits to `secrets/secrets.env` invalidate the configuration cache and trigger a re-run of affected tasks.

### Publishing

`make publish-snapshot` and `make publish-maven-central` take every secret from the macOS keychain, never from a file.
The GPG key's passphrase comes from `gradle-signing-password` (account `gpg-signing`), for the key that
`GPG_SIGNING_KEY_ID` names. Maven Central's user-token name and password come from `maven-central-username` and
`maven-central-password` (account `maven-central`). The Makefile's `GPG_ENV` and `MAVEN_CENTRAL_ENV` pass them to that
one Gradle command as `ORG_GRADLE_PROJECT_*` variables. `_check-gpg-env` and `_check-maven-central-env` run first and
fail on a missing entry, naming it but never printing a value. **Do not move the Maven Central credentials into
`~/.gradle/gradle.properties`**: every Gradle build on the machine is given that file. `publish-local` and
`publish-local-snapshot` need none of this, because the build signs only when `signingInMemoryKey` is set.

**Releases go through `make release`**, once the version bump and the three release notes (`CHANGELOG.md`,
`RELEASE_NOTES.md`, the docs site's `release-notes.md`) are merged to `develop`. It runs `make release-check`, which
publishes nothing and fails unless HEAD is a clean checkout of `origin/develop` that holds all of `origin/master`, so
`master` can fast-forward to it, whose release notes have a dated section and a `compare/PREVIOUS...VERSION` link, on
which every CI check and each `RELEASE_REQUIRED_JOBS` job passed, whose pull requests since the last release pass
`make release-prs` (Signed commits, below), and whose version Maven Central doesn't have yet. Then it runs `advisories`
and `ci-build`, lists those pull requests again, asks, refusing if HEAD moved after `release-check`, runs
`publish-maven-central`, pushes a signed tag with `release-tag`, and fast-forwards `master` to the release with
`release-promote`, whose push deploys the docs site; the GitHub release is a printed next step, described by
`make -s release-notes`. A hotfix release runs from `master` with `RELEASE_BRANCH=master` (see Hotfixes). Renaming a CI
job that `RELEASE_REQUIRED_JOBS` names breaks every release until the list is updated. After a partial release, finish
with the remaining targets: `release-check` refuses a version that is already published.

### Branches

Pull requests go to `develop`, never `master`: open them with `gh pr create --base develop`, since GitHub offers
`master`, the default branch, as the base. Branch from, plan against, and rebase onto `origin/develop`, and squash-merge
into it. `master` holds the last release: GitHub shows visitors its README, the docs site deploys from it, and
dependency submission reads it, so Dependabot alerts describe what consumers run. Only `make release` moves it,
fast-forwarding it to the release commit on `develop` (`make release-promote`, never forced), so never squash, merge,
or rebase `develop` into it, which would leave the two histories apart. The `Base Branch` workflow fails a pull request
into `master` from any branch but a `hotfix/` one, and `master`'s branch protection requires its `base-branch` check.
Both branches' protection requires the `test` and `GitGuardian Security Checks` checks, strictly, so a pull request
goes behind when its base moves. `develop`'s protection binds admins too, so a change reaches it only through a pull
request whose checks passed, and `gh pr merge --admin` can't skip that. `master`'s doesn't bind admins, since
`make release-promote` pushes the release to it directly.

Dependabot's version updates go to `develop` (`target-branch`), but its security updates always open against `master`,
whatever the config says: retarget each with `gh pr edit <number> --base develop`. A fix the last release can't wait for
goes to `master` from a `hotfix/` branch (see Hotfixes). `BranchWorkflowTest` pins the workflows' branches,
Dependabot's target, the Base Branch check, and the release's fast-forward, and `ReleasePrsTest` pins `release-prs`
across the switch to `develop` and a hotfix's merge-back.

#### Hotfixes

A fix the last release can't wait for goes to `master`, since `develop` holds work that isn't released:

1. Branch from `master` (`git switch --no-track -c hotfix/<name> origin/master`) and open the pull request with
   `gh pr create --base master`. A docs fix is live once it merges, since the docs site deploys from `master`.
2. For a patch release, make the version bump and its release notes on the hotfix branch too, and once it's merged, run
   `make release RELEASE_BRANCH=master` from an up-to-date `master` checkout. Its release notes are live from the
   merge, before the release publishes, and `make release-promote` has nothing to push.
3. Merge `master` into `develop`, through a branch of `develop`:

   ```bash
   git fetch origin
   git switch --no-track -c merge-master-into-develop origin/develop
   git merge --no-ff origin/master
   git push -u origin merge-master-into-develop
   gh pr create --base develop
   ```

   Once its checks pass, merge it with a merge commit, never a squash: `gh pr merge <number> --merge`. `develop` then
   holds everything `master` does, so the next release can fast-forward `master` again; `make release-check` fails one
   that couldn't. Don't open that pull request from `master` itself: it's behind `develop`, so it can't merge, and
   updating its branch would merge `develop` into `master`.

   Your merge commit is signed like any other, and `release-prs` skips the commits the last release holds in the pull
   request that brings that release, so the merge's pull request passes after a hotfix release. Merged before one, as
   for a docs-only fix, it brings commits GitHub signed when it squash-merged the hotfix, so the next release needs
   `RELEASE_ACCEPT_PRS` with that pull request's number, once you have read the hotfixes its failure lists. So does the
   first merge-back when two hotfix releases ship between releases from `develop`: it brings only part of the last
   release.

### Signed commits

**A release takes only pull requests whose commits the maintainer signed**, with the SSH key 1Password holds.
`make release-prs` lists each pull request merged since the version Maven Central has, and fails unless every commit in
it is signed by a key in git's `gpg.ssh.allowedSignersFile`, is GitHub's merge of its base branch into it ("Update
branch"), or is Dependabot's in a Dependabot pull request, whose changes it summarizes to be read. The pull request
whose merge brings the last release into the release branch skips the commits that release holds, since they were
published with it. Any other pull request counts them, since one that brings only part of a release could bring back a
change a later hotfix reverted. A failing pull request lists each unsigned commit with its author and, for a hotfix's,
the pull request whose merge made it. Each commit on the release branch's first-parent history
must also be the squash or merge commit of a pull request merged into `develop` or `master` (`MERGE_BRANCHES`), holding
that pull request's changes and nothing else; `master` took every pull request before `develop` existed. GitHub signs
squash merges and commits made through its API with its own key, so "Verified" can't tell the maintainer's commits from
a stolen token's, while the 1Password key signs nothing until the maintainer approves it.
`RELEASE_ACCEPT_PRS="<numbers>"`, given on the command line, accepts a pull request's unsigned commits once it has been
read, such as a contributor's.

**Release tags are signed too**, since the last release's tag is where the check starts: a tag moved past an
attacker's commit would leave it out. `make release-tag` makes an annotated tag signed with the same key and verifies
it before pushing, and `release-check` fails first if git can't sign one. `release-prs` requires the last release's tag
to carry its own name, to verify against `allowed_signers`, and to point at the same commit here and on GitHub. 3.7.0,
the last release before signed tags, is the one lightweight tag it accepts.

The signing setup lives in `.git/config` and `~/.config/git/allowed_signers`, outside the repo, so no pull request can
change it:

```bash
git config gpg.format ssh
git config user.signingkey "<your SSH public key>"
git config gpg.ssh.program /Applications/1Password.app/Contents/MacOS/op-ssh-sign
git config gpg.ssh.allowedSignersFile "~/.config/git/allowed_signers"
git config commit.gpgsign true
```

`allowed_signers` holds a line per key: `<email> namespaces="git" <public key>`. **Never commit with `--no-gpg-sign`
or turn signing off** to get past a signature that fails: 1Password asks to approve each one, so ask the maintainer to
approve it instead.

**The check runs from HEAD**, so a pull request that also edits `Makefile` or `scripts/release-prs.sh` could switch it
off, and Gradle runs HEAD's build scripts with the signing key and Maven Central credentials in its environment. Before
`make release`, read what changed in them since the last release with git, which no pull request can change:
`git diff <last release>..origin/develop -- Makefile scripts '*.gradle.kts' gradle gradle.properties`. Once a release
holds the script, its copy can run the check instead of HEAD's: `bash <(git show <last release>:scripts/release-prs.sh)
https://repo1.maven.org/maven2/com/readingbat/readingbat-core/maven-metadata.xml $(git rev-parse origin/develop)
"develop master"`.

### Docs Site

The zensical site lives in `website/readingbat-core/` (`make site` serves it). **Name Markdown extensions in
`zensical.toml` by `zensical.extensions.*`, never Material's `material.extensions.*`** — zensical remaps the Material
namespace only in YAML configs, so the TOML path fails with `No module named 'material'`. CI once hid this by also
installing `mkdocs-material`; it now runs zensical as `make site` does, with `uv run --locked` from `website/uv.lock`,
so both builds use the same packages and fail the same way. `docs.yml` pins uv's own version to one that setup-uv has
a bundled checksum for (`require-checksums`), so when Dependabot bumps setup-uv, that version can move up too.

## Project Architecture

### Content DSL Pipeline

The core innovation is a Kotlin DSL that defines programming challenges, which are evaluated at runtime via JSR-223
script engines:

1. **`Content.kt`** (in readingbat-core/src/main/kotlin/) defines content using `readingBatContent { }` DSL
2. **`ReadingBatContent`** holds three `LanguageGroup`s: `java`, `python`, `kotlin`
3. Each `LanguageGroup` contains `ChallengeGroup`s, each containing `Challenge`s
4. Content can be loaded from local files (`FileSystemSource`) or GitHub repos (`GitHubContent`)
5. **`ContentDsl.kt`** handles DSL code — `evalContentDsl()` reads it through `ContentSources` and evaluates it via
   Kotlin scripting
6. The DSL file and variable name are configured via `Property.DSL_FILE_NAME` and `Property.DSL_VARIABLE_NAME` (HOCON
   properties)

### Stored Content

`ContentLoader` loads the content, checks it for changes, and swaps in a new build. With `contentCachingEnabled` it
starts from a `ContentSnapshot`, the evaluated content as JSON in `content_snapshots`.

- **Increase `ContentSnapshot.FORMAT_VERSION`** with any change to the snapshot classes that a stored one can't be read
  through. An older format is ignored and the content is built again.
- **A challenge's key must cover everything its answers depend on**: a matching key reuses stored answers without running
  the challenge. The core version is part of it, so a change to parsing or evaluation reaches stored answers only with a
  version bump, not between two builds of one version.
- **Never swap in or save a build that had a failure.** `evalContent` replaces an include that fails with empty content,
  so a build can look complete with a whole repo missing. `ContentSources.failures` says whether it is, and `toSnapshot`
  throws an exception if so.
- **Read a repo's files through `ContentSources`**, never straight from its branch. It keeps each repo at one commit, and
  records what the content uses there. A push that changes none of that is skipped, so a file read any other way could
  change unnoticed. Scripts get it from a thread-local that `evalContentDsl` sets, so the DSL has to be evaluated on the
  calling thread, without the script pools' timeout.

### Dual Configuration System

The app uses a two-layer configuration pattern where most settings can come from either source:

- **`Property`** (sealed class): HOCON-based properties read from Ktor's `ApplicationConfig`. Each is a singleton
  object (e.g., `Property.DBMS_URL`, `Property.IS_PRODUCTION`). Properties are initialized in `Application.module()` via
  `assignProperties()`.
- **`EnvVar`** (enum): Environment variables that override HOCON values. Pattern:
  `EnvVar.X.getEnv(Property.X.configValue(...))`.
- Properties are backed by `System.setProperty()` after initialization, making them globally accessible.

### Authentication

- Form-based auth with salted password hashes and session cookies
- Session cookies are signed and encrypted (`SessionTransportTransformerEncrypt`, AES-128 + HMAC-SHA256) in
  `ConfigureCookies.kt`. This requires a `SESSION_SECRET` (env var) that is **mandatory in production** — the server
  will not start without it. It must be identical on every node (so cookies validate across instances), and rotating it
  invalidates all existing sessions. Generate one with `openssl rand -hex 32`.
- The browser session is rotated on login to prevent session fixation.
- OAuth (GitHub, Google) via `ConfigureOAuth` — providers are auto-configured when credentials are present in env vars,
  not gated on production mode. The `OAuthProvider` enum in `OAuthRoutes.kt` provides type-safe provider identification.
  OAuth logins require a verified email from the provider.

### Request Logging

- **Only logged-in users are recorded.** Every visitor to the public language and group pages gets a browser-session
  cookie, crawlers and bots included, so anything keyed on the cookie alone tracks bots. `saveServerRequest()` in
  `Intercepts.kt` returns before writing when the request has no login: no `server_requests` row, no `browser_sessions`
  row, and no duration `UPDATE`, since only the calls it records are timed. The active-user counts on the admin pages
  and in the Prometheus metrics therefore count logged-in sessions.
- **The logging path never runs under `testModule()`.** `intercepts()` installs `requestLogging()` only when
  `isSaveRequestsEnabled()`, which needs `IPGEOLOCATION_KEY`, and that is unset in tests and CI. A test of request
  logging must install `requestLogging()` itself, as `RequestLoggingTest` does.

### Page Generation

All HTML pages are generated server-side using Kotlinx.html (no templates). Each page has its own file in
`com.readingbat.pages` with a companion object function pattern (e.g., `ChallengePage.challengePage()`).
JavaScript for client-side interactivity is generated in `pages/js/`.

### Static Assets

Images, icons, Prism files, and `tailwind.css` are served from the jar at `/static` by
`staticAssetRoutes()`, registered by both `ReadingBatServer` and the Kotest `testModule` so the two
cannot drift. A CDN is now only a deployment option — set `STATIC_URL_PREFIX` (env var or
`readingbat.site.staticUrlPrefix`) to an origin and pages point there instead, while the app keeps
serving the files itself either way.

- **Build asset URLs with `StaticAssets.urlOf(...)`**, never `pathOf(STATIC_PATH, ...)`. Only the
  helper applies the configured prefix and the `?v=<version>` cache-buster that makes the one-year
  `max-age` safe — the filenames are not content-hashed, so a hardcoded path is an asset that cannot
  be invalidated. `Endpoints.STATIC_PATH` is for route registration and request matching only.
- **A missing asset answers 200, not 404** — the StatusPages handler returns the HTML not-found page
  with a 200 status. Any check of an asset must assert on content type or byte length; status tells
  you nothing. This is why the route could sit mounted at an absolute URL, serving nothing, for
  eight releases.

### Styling

`DESIGN.md` and `PRODUCT.md` are the design record — read them before changing anything visual.

- **`static/tailwind.css` is a checked-in build artifact that only regenerates on macOS** (the `isMac` guard in
  `readingbat-core/build.gradle.kts`), so editing the CSS or Kotlin sources anywhere else leaves it stale with no local
  signal. CI catches it, with the Linux build of the same Tailwind version: update `TAILWIND_VERSION` and
  `TAILWIND_SHA256` in `tailwind-css.yml` along with `bin/tailwindcss-v4`.
- Tailwind scans Kotlin sources by regex (`@source "../../kotlin/**/*.kt"`) and cannot evaluate expressions, so a class
  name must appear as a complete literal. Build them in `TwClasses.kt`, never by string concatenation. It scans nothing
  else: `source(none)` in `tailwind-input.css` stops it from reading the whole checkout, where words in the docs and in
  `bin/tailwindcss-v4` had made the stylesheet over four times as large. It can't tell a class name from any other word
  in a Kotlin file, so a comment that says "truncate" adds a rule, and the CSS check fails until the regenerated
  stylesheet is committed. Its log lists the rules that changed. On Linux, regenerate the file with
  `./gradlew :readingbat-core:tailwindBuild -PtailwindCli=<absolute path>`, naming the download that
  `tailwind-css.yml` uses.
- **Never signal state by color alone** (WCAG 2.1 §1.4.1) — pair every color with text or an icon. Answer results are
  the precedent: they carry `✓ correct` / `✗ try again` text plus an `aria-live` status region.
- The color tokens are split by use — see the comments in `tailwind-input.css`. Reserve red for wrongness, never for
  links, hover, or emphasis.
- Do not emit an inline `style` for a color that a Tailwind class already sets. The inline value wins, so re-toning the
  token becomes a silent no-op — the exact bug that hid `HEADER_COLOR` across 13 call sites.
- **Never rest a pixel-exact effect on an inline box.** An inline box is only as tall as the font's ascent plus descent:
  Blink rounds that to whole pixels, WebKit leaves it fractional. The selected language tab hides the divider by
  covering it with its own background nudged `top: 1px`, which lined up in Chrome and left a 0.36px hairline in Safari.
  The tabs are bottom-aligned inline-blocks so the box ends at the line box bottom in every engine; `PlaywrightTabsTest`
  guards it.
- **`100vw` includes the scrollbar.** `w-screen` / `min-w-screen` on a block inside the body's 8px margin is wider than
  the viewport and scrolls the page sideways — `min-w-screen` on the tab strip cost 23px of stray horizontal scroll. To
  make a block span the viewport, cancel the body gutter with `-mx-2` instead.

### Testing

Tests use Kotest with `StringSpec` style. Use `StringSpec()` with an `init {}` block (not the constructor lambda pattern):

```kotlin
class FooTest : StringSpec() {
  init {
    "test name" {
      // ...
    }
  }
}
```

The `readingbat-kotest` module provides `TestSupport` with helpers:

- `testModule()` — sets up a Ktor test application with content
- `forEachLanguage` / `forEachGroup` / `forEachChallenge` — DSL for iterating content
- `answerAllWith()` / `answerAllWithCorrectAnswer()` — integration test helpers for checking answers via HTTP
- Test content is defined in `readingbat-core/src/test/kotlin/com/readingbat/TestData.kt`
- Browser tests use Playwright (`com.microsoft.playwright:playwright`) and live in
  `readingbat-core/src/test/kotlin/com/readingbat/playwright/` (e.g., `PlaywrightAuthTest`, `PlaywrightEndpointTest`).
  These replaced the old Cypress specs.
- **Layout and visual regressions need more than Chromium.** `PlaywrightTabsTest` launches Chromium *and* WebKit and
  asserts tab-strip geometry in both, because the hairline it guards against was invisible to Chromium at every font
  size probed. The Java driver downloads all three browser binaries, but **not** the OS libraries they need: WebKit
  will not launch on `ubuntu-latest` without libgtk-4, gstreamer and friends, which the test workflow installs via
  `playwright install-deps webkit`. Chromium happens to run without that step, so a new WebKit spec is free locally on
  macOS and fails in CI until those deps are present.
- **Kover must not instrument the Kotlin compiler.** Its agent adds a `boolean[]` field to every class it instruments,
  and from 2.5.0 the compiler the scripting runtime embeds builds its token table by casting each static field of a
  class. An instrumented compiler fails every Kotlin script in the tests with `ExceptionInInitializerError` (`[Z cannot
  be cast to IElementType`). `configureCoverage()` excludes `org.jetbrains.kotlin.*`; keep that exclusion.
- **Never measure memory inside a test task.** Kover attaches the IntelliJ coverage agent to every `Test`
  task, and its `ClassFinder` holds a strong reference to every classloader it sees. Script evaluation creates
  a classloader per eval, so heap climbs about 1 MB per Kotlin eval under `./gradlew test` — and not at all in
  production or `./gradlew run`. That phantom leak survived a full investigation before a GC-root trace showed
  the agent holding it (#128). Disable Kover instrumentation for the task, or measure outside Gradle.
- **Generated call ids repeat across test applications.** `CallId` builds them from the JVM-wide `serverSessionId` and
  a counter that restarts with every application, so a later test app reuses ids an earlier one wrote to
  `server_requests`, whose `request_id` is unique. The insert then fails, and request logging swallows the error, so
  the row just never appears. Send a unique `X-Request-Id` header on any request a test expects to be logged.

### Key Dependencies

- **common-utils** (`com.pambrose.common-utils` modules, all on the catalog's `utils` version): `respondWith`/`redirectTo` take a `suspend` block as of 2.9.2
- **`FileSystemSource.file(path)` resolves against `pathPrefix` itself** since common-utils 4.x, so pass paths relative
  to the source root. Prepending `pathPrefix` as well doubles it — which is invisible for a `"./"` root and fatal for
  `"../"` (the Python test content), so a call site can be wrong for months before one language's content breaks.
- **Metrics use the Prometheus Java client 1.x** (`io.prometheus.metrics.*`, via common-utils 5 and prometheus-proxy
  4.2+): `labelValues(...)`, not `labels(...)`. Register collectors in `PrometheusRegistry.defaultRegistry`, which is
  what the embedded agent serves — anything registered with the old 0.x `CollectorRegistry` compiles and runs but is
  never scraped.
- **The Prometheus agent is embedded with prometheus-proxy's Ktor plugin** (`PrometheusAgent.kt`). It serves
  `defaultRegistry` in-process at `prometheus-proxy.agent.path` (`readingbat_metrics` by default), reads the rest of
  the `prometheus-proxy.agent` section and then `PROMETHEUS_PROXY` / `PROMETHEUS_AGENT_TOKEN`, and stays off without a
  proxy, which is why tests and dev runs never start it. It starts after `module()` returns, so the `agent_id` label is
  the server's `serverSessionId`, not the agent's launch id. Do not name a ReadingBat variable `PROXY_HOSTNAME` or
  `AGENT_TOKEN`: the embedded agent reads the standalone agent's variables too, and they win. The old `agent` section
  is not translated; `requireNoLegacyAgentSettings` stops startup while `agent.enabled` or `AGENT_ENABLED` is true.
  The agent's stop waits at most 5 s unless `prometheus-proxy.agent.stop-timeout` is set, not the plugin's 30 s:
  the plugin stops the agent before the server drains its requests, and Cloud Run kills the container 10 s after
  SIGTERM.
- **`utils` cannot move past the common-utils prometheus-proxy was built against.** prometheus-proxy depends on
  common-utils too, and Gradle resolves one version for both, so the catalog's `utils` is also the version the agent
  runs on. common-utils 6.0.0 is not binary compatible with 5.x: on prometheus-proxy 4.9.0, which was built against
  5.5.0, the agent and proxy fail with `NoSuchMethodError` on `AdminConfig.<init>`, and `PrometheusAgentTest` fails
  in `beforeSpec`. Before a major `utils` bump, check the version a prometheus-proxy release requires in its POM
  (`https://repo1.maven.org/maven2/com/pambrose/prometheus-proxy/<version>/prometheus-proxy-<version>.pom`), and wait
  for a release built on the new major, as 4.10.0 is for 6.0.0.
- **Check every Kotlin bump for the scripting leak.** The Kotlin scripting runtime follows `kotlin`. The JSR-223
  engine in 2.4.20 and 2.4.21 kept every script state's compiler environment (~27 MB) reachable, and the script pools
  start a new state for every evaluation, so heap grew with every Kotlin challenge evaluated. readingbat-core held the
  runtime `strictly` at 2.4.10 until 2.5.0 freed the state again. To check a new version, run
  `readingbat-java-content`'s `ContentTests` on a 2 GB heap with GC logging: on 2.4.21 its Kotlin sweep dies with
  `OutOfMemoryError`, while 2.4.10 and 2.5.0 level off near 600 MB after GC. 2.5.0's engine is slower, though: the
  Kotlin sweep takes about 17 s against 2.4.10's 11 s.
- **A renamed module never shows up as outdated.** Dependabot and `make versions` only look for newer versions of the
  module already named, which is how Testcontainers sat on `org.testcontainers:postgresql` 1.21.4 after 2.x moved
  PostgreSQL support to `org.testcontainers:testcontainers-postgresql`. When a dependency's version stops moving,
  check the library's own release notes.
