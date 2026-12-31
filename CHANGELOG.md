# Changelog

All notable changes to ReadingBat Core are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [3.10.0] - 2026-12-31

A security release. A crafted link to a class summary could run script in the account of the teacher who opened it, so **upgrade if teachers use your site**. A push that breaks a challenge also no longer takes it off the site, and clearing answers deletes them. There is no new migration since 3.9.0.

### Added

- **`make advisories` checks the shipped libraries for security advisories.** It uses the new `com.pambrose.advisories` Gradle plugin, which reads GitHub's advisory database and the advisories in each library's own repository, which Dependabot can miss. `make release` runs it before the build, and a new workflow runs it every week

### Changed

- **The stylesheet is 18 KB instead of 79 KB**, or 4.5 KB instead of 17 KB compressed. Tailwind looked for class names in every file of the checkout, so words in the docs, the tests, and its own binary became rules that no page uses. It now reads only the Kotlin sources, which name every class the pages use. **If your group or challenge descriptions contain HTML with Tailwind classes, check how they look after upgrading**: a class that no page of ReadingBat's own uses no longer has a rule
- **A push that breaks a challenge no longer takes it off the site.** The rest of the push goes live, and the broken challenge keeps its old source and answers until a push fixes it, through restarts too. The admin page names the challenges kept in an old version. This needs stored content. A challenge with no old version, such as a new one, has a page that says it is unavailable
- **"Clear answer history" deletes the answers.** It used to keep a blank answer for each question, even for challenges the student had never tried, so a teacher's group page counted that student as having started them all
- **"# that started" on a teacher's group page counts only students who have given an answer.** It also counted those who left every box empty, or who had cleared their answers. "Avg correct" is the average over the students who started, so it can go up

### Removed

- `User.resetHistory`, `User.correctAnswersKey`, and `User.challengeAnswersKey`. `User.clearAnswers` replaces `resetHistory`: it takes the challenges to clear, and deletes their answers, check marks, and likes. The keys were only for the forms that cleared answers, which no longer need them

### Security

- **A crafted link to a class summary could run script in the account of the teacher who opened it.** The page put the link's group name into its own script unescaped. It now uses only the names of groups that exist, and escapes them. Sending such a link took the class code, which every enrolled student has. All earlier versions since 1.3.0 are affected, so upgrade if teachers use your site
- **Three libraries move past known vulnerabilities**, one high (in github-api) and five medium. ReadingBat gives github-api only the repo, branch, and tag names in your content DSL, so the high one, where a name from a user can redirect a request, needs a DSL file you don't trust. A Gradle build that uses ReadingBat gets all three versions

### Fixed

- **Deleting a class asks first even if its description has an apostrophe.** The apostrophe broke the prompt's script, so the browser deleted the class at once. The prompts for clearing a group's or a challenge's answers had the same problem with their names
- **Checking answers no longer hangs on "Checking answers..."** when the server replies with a page instead of the results, as it does once the login has expired or the challenge is gone, or doesn't reply at all. The page now asks the student to reload it and try again, and does the same for a like or dislike. Clicking like or dislike during a check no longer cancels the check
- **Quotes or an `&` in a group or challenge name no longer break the challenge's page.** With a double quote, it couldn't check answers or save likes. With an `&`, or a `+` in the challenge's name, both used the wrong name. With an apostrophe, a visitor who opened the challenge from its group's page wasn't asked to log in
- **One challenge that can't be evaluated no longer breaks other pages.** The student summary for its language, the class summary for its group, their live updates, and "Clear answers" for its group all failed with it. The summaries now leave its answers out, and clearing the group's answers clears them too
- **A teacher's group page, class summary and student summary no longer miss their last update on a busy server.** The server could close the connection before it had sent everything, which left the last challenge without its numbers
- **A challenge whose script fails or never ends is run once, not on every visit.** A script in an endless loop can't be stopped, and each visit to its challenge started another, which used a CPU until the server exited. The server now remembers a script that ran out of time until the challenge's source changes or "Reset ReadingBat Content" is used, and visitors who open a challenge at the same time share one evaluation. The first script still runs until the server exits. After any other failure the challenge is tried again an hour later, since the cause may have passed
- **The new `challenge_evaluation_failed_count` metric counts challenges the server couldn't evaluate** after loading content. They were only logged, and `content_build_failed_count` doesn't include them

### Dependencies

- common-utils 6.1.0 → 6.2.0. It is binary compatible, and moves okhttp, which comes with it, from 4.12.0 to 5.4.0
- github-api 1.330 → 1.332
- Jackson 2.23.0 → 2.23.1, which several libraries bring in
- ClassGraph 4.8.200 → 4.8.201, which Kotest brings into `readingbat-kotest`

## [3.9.0] - 2026-12-23

A content release. The server keeps its evaluated content in the DBMS, so a restart serves it at once instead of downloading and compiling it again, and changes to the content repos reach the site without a restart. **It adds a table, so run `make dbmigrate` before deploying**; that command, broken since June 2025, works again.

### Added

- **Evaluated content is stored in the DBMS, so a restart serves it at once.** With `contentCachingEnabled` on, the server used to download and evaluate its content at every start, showing the loading page meanwhile, and then evaluate each challenge the first time someone opened it. It now keeps the groups, challenges, source, and answers in the new `content_snapshots` table and starts from them, without a script engine or GitHub. **Run `make dbmigrate` before deploying**, as the role the server signs in with, so that it owns the table: without the table the server still starts, but builds its content each time. The first start on this version builds the content once more, to fill the table
- **Changed content is picked up without a restart.** At startup and every 10 minutes the server compares the files its content uses, at their repos' newest commits, its own DSL file, and the readingbat-core version with those the content was built from. If one differs, it builds the new content in the background, evaluating only the challenges that changed, and serves the old content until the new is complete. If a `Content.kt` or a repo fails to load, the result is never served or stored in place of content that did load; the new `content_build_failed_count` metric counts the failures. A single challenge that can't be evaluated is only logged, and the new content goes live without its answers. `readingbat.content.checkIntervalMins`, or `CONTENT_CHECK_INTERVAL_MINS`, sets the interval, and 0 checks only at startup. **A push to an included repo now runs on the server within minutes**
- **"Check for New Content" on the system admin page** runs that check at once, so a push doesn't have to wait for the next one. The page's log says what it found, including why a check failed
- The system configuration and admin pages show when the content was built, from which commits, and how many of its challenges have been evaluated
- **`make db-start` stands up a local database.** It starts PostgreSQL 18 in a Docker container on `localhost:5432`, creates the `readingbat` database if it is missing, and applies any new migrations, whatever database `DBMS_URL` names. `make db-stop` stops the container and keeps its data, and `make db-reset` drops the database and creates it again. They replace the README's `docker run` command, which created no `readingbat` database

### Changed

- **A production server evaluates every challenge in the background after it loads content**, whether or not the content is stored, so that most are ready before anyone opens them. Until it finishes, a page that needs a challenge it hasn't reached yet still waits for it
- **GitHub repos are read as one archive per repo**, instead of about seven API calls for each challenge group. Without `GITHUB_OAUTH` or `~/.github` credentials they are now read anonymously, where listing a repo's files used to fail
- **The server waits at most two minutes for a challenge's script.** One that never ended would have held up every later content update. A script in an endless loop can't be stopped, so it goes on using a CPU until the server exits
- "Reset ReadingBat Content" on the system admin page builds the content once, not twice, and other admin commands no longer wait for it. `sysAdminRoutes` lost its `resetContentFunc` parameter
- **The Tailwind CSS check runs on Linux**, with the Linux build of the same Tailwind version, checked against its published SHA-256 hash. GitHub often had no macOS arm64 runner free, so the job failed after waiting 15 minutes, and `make release` needs it to pass

### Removed

- Four admin buttons that stored content leaves without a use, and their endpoints. On the system admin page: "Reset Challenges Cache", since computing stored answers again gives the same ones; "Load All Challenges", since the server evaluates every challenge itself; and "Delete all content in content cache". On `/admin`: "Delete All Data", which only emptied the same cache, whatever it said. "Reset ReadingBat Content" replaces what is stored, and the site stays up meanwhile
- `ContentCaches`, the in-memory caches of DSL code, source code, and directory listings, whose entries never expired, so they would have hidden changed content. The directory cache's key also left out the repo, so two repos with the same path would have shared an entry

### Fixed

- **Language and group pages no longer run a query for each challenge when someone is signed in.** They look up all of a user's completed challenges in one query, and in none while a teacher has a class active. On readingbat.com, `/content/python` took about 2 seconds for a signed-in user
- The `sources_cache_size` metric covers the challenges of included repos, whose answers were cached where it didn't look
- **`make dbmigrate`, `dbinfo`, `dbvalidate`, and `dbclean` work again.** They call tasks of the Flyway Gradle plugin, which was removed from the build in June 2025. The plugin is back, at the version the tests' Flyway uses, and works on the database that `DBMS_URL`, `DBMS_USERNAME`, and `DBMS_PASSWORD` name, from `secrets/secrets.env` or the shell, instead of a fixed one on `localhost:5433`. `make dbclean`, which drops everything, refuses any address but `localhost:5432`, since another port can be a tunnel to production, and refuses to run while a `FLYWAY_*` variable or `flyway.*` property is set, since those can name another database

## [3.8.0] - 2026-12-20

A security and release-process release. prometheus-proxy moves to 4.11.0, a security release whose Netty 4.2.22.Final fixes two high-rated advisories, one a denial of service in the HTTP/2 code the embedded agent's gRPC connection runs on, and common-utils moves to 6.1.0 with it. The agent's stop is bounded at 5 seconds, `forEachChallenge` failures carry their exceptions, and a release now takes only pull requests whose commits the maintainer signed, cut from a new `develop` branch.

### Changed

- **A release takes only pull requests whose commits the maintainer signed.** The new `make release-prs`, which `make release-check` runs, lists the pull requests merged since the version Maven Central has, and fails unless each of their commits is signed by a key in git's `gpg.ssh.allowedSignersFile`, is GitHub's merge of `master` into the pull request, or is Dependabot's, whose changes it summarizes to be read. Each commit on `master` must hold only its pull request's changes. `make release-tag` now makes an annotated tag signed with the same key, and the last release's tag must verify, carry its own name, and match GitHub's; 3.7.0, the last lightweight tag, is the exception. `make release` lists the pull requests again before it asks, and refuses if HEAD moved after `release-check`. `RELEASE_ACCEPT_PRS`, given on the command line, accepts a pull request's unsigned commits by number once it has been read
- **The Prometheus agent's stop waits at most 5 seconds**, not the Ktor plugin's 30, unless `prometheus-proxy.agent.stop-timeout` gives a time. The plugin stops the agent before the server drains its requests, and Cloud Run kills a container 10 seconds after SIGTERM, so a stop that hung for 30 seconds would cut the drain short. A stop normally takes far less; this only bounds the wait
- **The docs workflow builds the site from `website/uv.lock`**, with `uv run --locked` as `make site` does, instead of `pip install zensical`, which took whatever release PyPI served; uv itself is a fixed version checked against setup-uv's bundled checksum. It no longer runs on pushes to `main`, a branch the repo doesn't have, which anyone with write access could have created to run the build
- **Pull requests go to a new `develop` branch, and `master` holds the last release.** `master`, still the default branch, moves only when `make release` fast-forwards it to the release commit (the new `make release-promote`, never forced, run after the release tag is pushed), or when a `hotfix/` branch's pull request merges; `make release RELEASE_BRANCH=master` cuts a hotfix release. `make release-check` refuses a release `master` couldn't fast-forward to, and requires the docs site's build rather than its deploy, which now happens only when `master` moves, so the site no longer describes a version Maven Central lacks. A new Base Branch workflow fails a pull request into `master` from any branch but a `hotfix/` one. Tests, Tailwind CSS, and zizmor run on both branches, Gradle's cache is saved on both, and Dependabot's version updates target `develop`. `make release-prs` accepts a pull request merged into `develop` or `master`, and the pull request that merges the last release into `develop` skips the commits that release holds, so a released hotfix's merge-back passes. A failing pull request lists each unsigned commit with its author and the pull request whose merge made it, and says a merge-back needs `RELEASE_ACCEPT_PRS` only when it brings an unreleased hotfix `BranchWorkflowTest` and `ReleasePrsTest` pin all of it, and AGENTS.md gains Branches and Hotfixes sections
- **Coverage uploads sign in to Codecov with GitHub's OIDC token** for the run, so the repository no longer keeps a `CODECOV_TOKEN` secret that the branch's own Gradle build, running earlier in the same job, could read. `dependency-submission.yml` now skips a manual run on any branch but `master`, whose Gradle scripts would otherwise run with its write token

### Removed

- `.codeclimate.yml`, a 2020 checkstyle config for Java files that this Kotlin project hasn't used, along with the repository's Code Climate webhook

### Fixed

- **`forEachChallenge` failures carry their exceptions.** It reports failed challenges through Kotest's `forAll`, which keeps only each exception's message, so a content repo's CI showed that a challenge failed but not where the exception came from; #127's `ScriptException` went undiagnosed for that reason. The error it throws keeps `forAll`'s summary, with the first failure as its cause and the rest as suppressed exceptions. `forEachFuncInfo`, built on it, does the same, and the signatures are unchanged
- **Test stderr shows in the console.** The root build's `testLogging` listed `STANDARD_ERROR` and then set `showStandardStreams = false`, which removes both stream events, so anything a test wrote to stderr reached only the JUnit XML report

### Dependencies

- Gradle 9.9.3 → 9.9.4
- prometheus-proxy and prometheus-proxy-ktor 4.8.0 → 4.11.0. 4.11.0 is a security release: its Netty 4.2.22.Final fixes CVE-2026-147423 and CVE-2026-147407, both rated high, and CVE-2026-147405, and the first is a denial of service in the HTTP/2 code the embedded agent's gRPC connection runs on. The plugin now logs a WARN for a `prometheus-proxy.agent` key it doesn't read, naming the nearest one; ReadingBat's keys are all settings
- common-utils 5.5.0 → 6.1.0, the version prometheus-proxy 4.11.0 is built against. 6.x is not binary compatible with 5.x, so the two move together: prometheus-proxy 4.9.0, built against 5.5.0, fails on 6.0.0 with `NoSuchMethodError`. 6.1.0 is binary compatible with 6.0.0 for JVM consumers
- Ktor 3.6.2 → 3.6.3
- Exposed 1.6.1 → 1.6.2
- Dokka 2.3.0 → 2.3.1
- Flyway 13.13.0 → 13.15.0
- logback-classic 1.6.8 → 1.6.10
- Cloud SQL socket factory 1.31.1 → 1.31.3
- Kotest 6.2.7 → 6.3.0, Playwright 1.65.2 → 1.66.1
- detekt 2.0.0-alpha.7 → 2.0.0-alpha.8
- kotlinter 5.7.0 → 6.0.0
- Website: zensical 0.1.4 → 0.1.6 (zensical-ui 0.0.44 → 0.0.45)

## [3.7.0] - 2026-12-02

A monitoring and toolchain release. The Prometheus agent now runs inside the server through prometheus-proxy's Ktor plugin, and Kotlin moves to 2.5.0, with the Kotlin scripting runtime following it now that 2.5.0's engine frees each script state again. **Upgrading needs a settings change:** the agent is configured by the `prometheus-proxy.agent` section of `application.conf` and `PROMETHEUS_PROXY`, and startup fails while `agent.enabled` or `AGENT_ENABLED` is `true` (see Removed). Answer inputs also get an edge with enough contrast to see.

### Changed

- **The Prometheus agent is embedded with prometheus-proxy's Ktor plugin** (`com.pambrose:prometheus-proxy-ktor`), in place of `startAsyncAgent`. The plugin starts the agent once the server has started, stops it as the server stops, and serves the server's metrics registry in-process at a proxy path, `readingbat_metrics` unless `prometheus-proxy.agent.path` names another, so the server no longer needs the agent to scrape its own `:8083/metrics`. Its settings are the `prometheus-proxy.agent` section of `application.conf`, then `PROMETHEUS_PROXY`, `PROMETHEUS_AGENT_TOKEN`, and `PROMETHEUS_PROXY_CERT`; without a proxy the agent stays off. The System Configuration page shows whether it is off, connecting, or connected, and to which proxy
- **The Kotlin scripting runtime is no longer pinned to 2.4.10.** It follows Kotlin to 2.5.0, whose JSR-223 engine frees each script state again. On a 2 GB heap, `readingbat-java-content`'s `ContentTests` levels off near 600 MB after GC on 2.5.0, as on 2.4.10, where 2.4.21 runs out of memory partway through the Kotlin sweep. The `strictly 2.4.10` constraint is gone from the published metadata, so a consumer that pinned the runtime itself, as `readingbat-java-content` did, should drop its pin. 2.5.0's engine is slower: the Kotlin sweep takes about 17 s against 11 s on 2.4.10
- **Kover no longer instruments the Kotlin compiler's classes** (`org.jetbrains.kotlin.*`). Its agent adds a `boolean[]` field to each class it instruments, and Kotlin 2.5.0's compiler, which the scripting runtime embeds, reads its token types from a class's static fields, so every Kotlin script evaluated under `./gradlew test` failed with `ExceptionInInitializerError`. Coverage of ReadingBat's own classes is unchanged
- **The `agent_id` label on every metric is the server process's id**, not the agent's launch id, since the plugin starts the agent after the metrics are set up. It is still unique per process, so replicas behind a consolidated path stay apart
- **CodeQL code scanning is off until it supports Kotlin 2.5.** Its build fails on 2.5.0 ("CodeQL currently supports versions below 2.4.30"), and a failed analysis on `master` would block `make release-check`, so the repository's default setup is set to `not-configured`. `AGENTS.md` has the command that turns it back on
- **The docs workflow builds and deploys in separate jobs.** `docs.yml`'s `build` job makes the site and uploads the `github-pages` artifact, and `deploy` publishes it. Re-running a failed deploy now reuses the artifact the build already uploaded. When one job did both, a re-run uploaded a second artifact and `deploy-pages` failed on "Multiple artifacts named github-pages". The job is still named `deploy`, which `make release-check` requires

### Fixed

- **Answer inputs have a visible edge.** Their `border-gray-400` utility outranked the base layer's Field Border and drew the edge at `#99A1AF`, 2.6:1 on white, under the 3:1 WCAG asks of a control's boundary. They now use the Field Border token, `#767676`, at 4.5:1. `PlaywrightAnswerInputTest` checks every side of every answer input
- **`DESIGN.md` describes the language tabs and the Micro style as they render.** The tabs are regular weight, not bold, and the clear-history control is 85% regular, not bold; only the admin buttons are bold

### Removed

- **The `agent` section of `application.conf` and `AGENT_ENABLED` no longer configure the agent, and startup fails while `agent.enabled` or `AGENT_ENABLED` is `true`,** naming the replacement, so a deployment cannot lose its metrics without a word. Move `agent.proxy.hostname` to `prometheus-proxy.agent.proxy` (or `PROMETHEUS_PROXY`), `agent.consolidated` to `prometheus-proxy.agent.consolidated`, and each `agent.pathConfigs` entry to `prometheus-proxy.agent.paths`. Set `prometheus-proxy.agent.path = agent_metrics` to keep a Prometheus job that scrapes the old path

### Dependencies

- Kotlin 2.4.21 → 2.5.0, and the Kotlin scripting runtime 2.4.10 → 2.5.0
- common-utils 5.4.0 → 5.5.0
- Jython 2.7.4 → 2.7.5
- Playwright 1.65.1 → 1.65.2
- prometheus-proxy 4.7.0 → 4.8.0, and prometheus-proxy-ktor 4.8.0 added

## [3.6.2] - 2026-11-30

A dependency release. ReadingBat no longer pulls in the Resend email client, which takes `org.json:json` and its medium-severity advisory (CVE-2026-59171) off the classpath, for the server and for anything that depends on `readingbat-core`. Gradle and a set of libraries are also bumped. No configuration or upgrade steps are required; this is a drop-in bump from 3.6.1.

### Added

- **Gradle dependencies are submitted to GitHub's dependency graph.** The new `dependency-submission.yml` workflow resolves `runtimeClasspath` on each push to master and submits it, so Dependabot alerts now cover the Kotlin and Java dependencies. Before, the graph listed no Gradle manifests, and an empty alert list said nothing about them. Build tools are left out, because alerts cannot tell them from runtime libraries
- **`make release` cuts a release, modeled on prometheus-proxy's.** It runs `make release-check`, then `make ci-build`, asks before publishing, publishes `readingbat-core` and `readingbat-kotest` to Maven Central, and pushes the version's tag with `make release-tag`. It then prints the `gh release create` command for the GitHub release, whose description `make release-notes` takes from `RELEASE_NOTES.md`. `make release-check` publishes nothing and fails unless the version is final and HEAD is a clean checkout of `origin/master`. The version also needs a dated section in `CHANGELOG.md`, `RELEASE_NOTES.md`, and the docs site's release notes, each with a compare link from the previous release's tag. Its tag, if any, must be on HEAD; Docker must be running; every CI check and each required job (`test`, the Tailwind CSS check, zizmor, and the docs deploy) must have passed for HEAD; and Maven Central must report the version unpublished

### Changed

- **`make publish-snapshot` and `make publish-maven-central` read Maven Central's credentials from the macOS keychain**, from the entries `maven-central-username` and `maven-central-password` (account `maven-central`), as they already read the GPG key's passphrase. They pass them to the publishing command alone, so the credentials no longer need to live in `~/.gradle/gradle.properties`, which every Gradle build on the machine is given. A missing entry fails before Gradle starts, naming the entry but never a value. The README's Development Commands section lists the `security` commands that add them
- `CLAUDE.md` is renamed `AGENTS.md`
- **`readingbat-core` declares logback itself.** prometheus-proxy 4.7.0 no longer brings in `logback-classic`, which was ReadingBat's only SLF4J backend, so without it SLF4J falls back to its no-op logger and the server logs nothing. `readingbat-core` now depends on `logback-classic` 1.6.8 at runtime scope, the version prometheus-proxy 4.6.0 supplied, and the published POM carries it, so the server and consumers keep the same logging
- **detekt's `StringShouldBeRawString` rule ignores `\n`.** detekt 2.0.0-alpha.7 turns the rule on by default, and it flags a string with more than two escapes. `config/detekt/detekt.yml` keeps it on but excludes `\n`, because a raw string would need a literal line break for each one. `SharedToJsonTest` now writes its JSON fragments as raw strings
- Bumped version to 3.6.2

### Removed

- **The Resend email client (`com.resend:resend-java`).** ReadingBat sends no email through Resend. common-utils' `email-utils` still provides the `Email` type, but it also brought in `resend-java` for a `ResendService` that ReadingBat never used. The dependency now excludes it, and the exclude is written to the published POM and module metadata, so consumers of `readingbat-core` stop getting the jar as well, along with OkHttp 5 (`okhttp-jvm` 5.4.0) and `org.json:json`, which came in only through it. OkHttp 4.12.0 stays: common-utils' `service-utils` sends Zipkin traces with it
- The `RESEND_API_KEY` and `RESEND_SENDER_EMAIL` environment variables and the `readingbat.site.resendApiKey` and `readingbat.site.resendSenderEmail` properties, which nothing read, along with `Property.RESEND_API_KEY`, `Property.RESEND_SENDER_EMAIL`, their `EnvVar` entries, and `Property.envResendApiKey` and `Property.envResendSender`. A deployment that still sets them can drop them; they are ignored

### Security

- **`org.json:json` is off the classpath.** It came in only through `resend-java`, and version 20250517 carries a medium-severity advisory (CVE-2026-59171)

### Dependencies

- Gradle 9.8.2 → 9.9.3
- Ktor 3.6.1 → 3.6.2
- common-utils 5.2.0 → 5.4.0
- Dokka 2.2.0 → 2.3.0
- Exposed 1.6.0 → 1.6.1
- Flyway 13.12.0 → 13.13.0
- prometheus-proxy 4.4.1 → 4.7.0
- logback-classic 1.6.8, now a direct runtime dependency instead of coming through prometheus-proxy
- kotlinx-serialization 1.12.0 → 1.13.0
- PostgreSQL driver 42.7.14 → 42.7.15
- Cloud SQL socket factory 1.30.2 → 1.31.1
- Kotest 6.2.6 → 6.2.7, Playwright 1.64.0 → 1.65.1
- detekt 2.0.0-alpha.6 → 2.0.0-alpha.7
- Resend 4.30.0 → removed
- GitHub Actions: setup-java 6.1.0 → 6.3.0, setup-gradle 6.4.0 → 6.4.1, zizmor-action 0.8.0 → 0.8.1
- Website: zensical 0.0.74 → 0.1.4 (zensical-ui 0.0.41 → 0.0.44, and deepmerge is no longer needed), pymdown-extensions 12.3 → 13.1.2, Markdown 3.11.2 → 3.11.4, PyYAML 6.0.3 → 6.0.4, click 8.5.0 → 8.5.1

## [3.6.1] - 2026-11-03

An admin-page release. The Sessions page shows when each session logged in and where it was, and no longer splits one session across several rows. No configuration or upgrade steps are required; this is a drop-in bump from 3.6.0.

### Changed

- **The Sessions page shows each session's login time.** The "Last Activity" column, which showed how long ago the session's latest request was, is now a "Date" column with the login time as `MM/dd/yy HH:mm` in the server's time zone, which the header names (for example `Date (UTC)`). Logging in rotates the browser session to a fresh id, and its `browser_sessions` row is written on the first request after that, so the row's `created` is the login time. Rows are sorted by it, newest first, in place of most recent activity
- **City, State, and Country are one Location column**, joined with commas, leaving out blank and `Unknown` parts
- **The Remote Host, ISP, and User Agent columns are gone, and they no longer split a session.** The sessions query grouped by IP address, ISP, and user agent along with the session, so a session whose IP or user agent changed partway through showed as several rows with its request count divided among them. It now groups by session, user, and location, so a session is one row unless its IP moves to a different city
- The Sessions page covers the last 7 days by default, up from 2, including from the Current Sessions link on the Admin Preferences page
- Bumped version to 3.6.1

### Dependencies

- Resend 4.29.0 → 4.30.0

## [3.6.0] - 2026-11-02

The server connects to PostgreSQL with the PostgreSQL JDBC driver instead of pgjdbc-ng, whose last release bundles a Netty with a critical CVE and no fix coming. The minor version moves because deployments must change their database URL.

**Upgrade step required.** `DBMS_URL` must move to the PostgreSQL driver's form: `jdbc:pgsql://host:port/readingbat?ssl.mode=Require` becomes `jdbc:postgresql://host:port/readingbat?sslmode=require`. Leave `DBMS_DRIVER_CLASSNAME` unset, or set it to `org.postgresql.Driver`. A deployment still on the old settings fails at startup with a message naming the replacement, rather than starting with settings the new driver would misread.

### Changed

- **The database driver is now the PostgreSQL JDBC driver (`org.postgresql:postgresql`).** It was already on the runtime classpath for Cloud SQL, and the database tests already run against it. `DBMS_DRIVER_CLASSNAME` now defaults to `org.postgresql.Driver` and `DBMS_URL` to `jdbc:postgresql://localhost:5432/readingbat`. Exposed picks its `PostgreSQLDialect` for the new URL in place of `PostgreSQLNGDialect`, which differs only in forcing auto-commit around `SchemaUtils` create and drop calls, which the server does not make; migrations run through Flyway
- **pgjdbc-ng settings are rejected at startup.** `DbmsSettings.requireSupportedDbmsSettings` runs before the connection pool is built and fails on the pgjdbc-ng driver class, on a `jdbc:pgsql:` URL, and on a `jdbc:postgresql:` URL that still carries pgjdbc-ng's `ssl.mode` parameter, which the PostgreSQL driver would ignore without a word. The messages never echo the URL, which can carry a password. Old settings are not translated, since any other pgjdbc-ng-only URL parameter would be dropped silently
- The test configs, the configuration examples, the `TransferUsers` utility, `README.md`, `llms.txt`, `docs/deployments.md`, and the docs site's configuration page use the `jdbc:postgresql:` form
- Bumped version to 3.6.0

### Removed

- `com.impossibl.pgjdbc-ng:pgjdbc-ng-all`

### Security

- **The server's database connection no longer runs through Netty 4.1.63.** `pgjdbc-ng-all` 0.8.9, its final release (May 2021), bundles Netty 4.1.63 relocated under `com.impossibl.shadow.io.netty`, and the server's TLS connection to the database went through it. Docker Scout reports one critical (CVE-2026-75595) and seven high CVEs against that Netty, all fixed in later 4.1.x releases that pgjdbc-ng will never ship. Because its `pom.properties` also won the duplicate in consumers' fat jars, scanners reported that Netty and missed the 4.2.x the server actually uses for HTTP

## [3.5.1] - 2026-11-02

A memory-fix release. 3.5.0 moved Kotlin script evaluation to Kotlin 2.4.21, whose JSR-223 engine keeps every script state reachable while the script pools start a new state for every evaluation, so heap grew with every Kotlin challenge a server evaluated — enough to exhaust a 2 GB heap over `readingbat-java-content`'s Kotlin challenges. The scripting runtime is pinned back to 2.4.10, and the pin is published, so consumers get it without one of their own. The test setup also moves to Testcontainers 2.x and drops the Docker workarounds and the unused CI database that had built up around it, and `make ci` runs the GitHub checks locally.

No configuration or upgrade steps are required; this is a drop-in bump from 3.5.0. Anything that depends on `org.testcontainers:postgresql` 1.x alongside `readingbat-kotest` should move to `org.testcontainers:testcontainers-postgresql` 2.x as well, since both modules carry `org.testcontainers.containers.PostgreSQLContainer`.

### Added

- **`make ci` runs the GitHub CI checks locally**, in the order a failure would surface: `ci-css` regenerates the Tailwind CSS and fails if it differs from git (`tailwind-css.yml`; skipped off macOS arm64, where `bin/tailwindcss-v4` cannot run), `ci-build` runs `./gradlew build koverXmlReport` (`test.yml`), `zizmor` audits the workflows (`zizmor.yml`), and `ci-docs` builds the KDocs and the docs site without deploying (`docs.yml`, which otherwise only runs after a merge to master). `make -k ci` keeps going past a failure. The Codecov upload, the Pages deploy, and the checks GitHub runs as apps or repository settings cannot run locally

### Changed

- **Request logging records logged-in users only.** Every visitor to the public language and group pages is handed a browser-session cookie, and every request that carried one was written to `server_requests` (anonymous ones under the `unknown-user` placeholder) with a `browser_sessions` row created on first sight, so crawlers and bots that keep cookies filled both tables. A request without a login now writes neither and skips the duration `UPDATE` that followed every request, and a new anonymous visitor no longer triggers an ipgeolocation.io lookup; the lookup waits for a logged-in user's first request. The active-session counts on the Sessions and System Configuration pages and in the Prometheus metrics count logged-in sessions only. Rows already in the tables are left alone
- **Testcontainers moves to 2.x.** 2.x publishes PostgreSQL support as `org.testcontainers:testcontainers-postgresql`; the old `org.testcontainers:postgresql` module stops at 1.21.4, and neither Dependabot nor `make versions` offers a move to a renamed module, so the dependency had been silently stuck there. `TestDatabase` uses the new non-generic `org.testcontainers.postgresql.PostgreSQLContainer`; the `org.testcontainers.containers` class it replaces is deprecated in 2.x
- The test task no longer pins the Docker API version (`DOCKER_API_VERSION` and `-Dapi.version`, both 1.44). Testcontainers pings Docker at API 1.44 whenever no version is configured, so the pin only restated the default
- The test task no longer disables Ryuk, Testcontainers' cleanup container, so the PostgreSQL container is removed even when the test JVM is killed. Ryuk was disabled because it could not mount Docker Desktop's raw engine socket, which the old macOS setup routed Testcontainers through; Docker Desktop's regular socket works with both Testcontainers and Ryuk
- `docs/TEST_CONTAINERS_DOCKER_SETUP.md` is rewritten for a setup that needs no steps. It drops the raw-socket symlink, the `~/.testcontainers.properties` entries, the IntelliJ settings, and the API version pin, explains what a "client version 1.32 is too old" error actually means, and tells anyone who followed the old steps which settings to remove
- The CI test workflow no longer starts a PostgreSQL service container or passes `DBMS_URL`, `DBMS_USERNAME`, and `DBMS_PASSWORD` to the build. Nothing used them: the only reader of those variables is the connection pool that `Application.module()` creates, no test calls `Application.module()`, and the database tests start their own container through `TestDatabase`. The full suite passes with `DBMS_URL` pointed at a port nothing listens on
- The test container runs PostgreSQL 17 (`postgres:17-alpine`), up from 16
- Bumped version to 3.5.1

### Fixed

- **Kotlin script evaluation no longer exhausts the heap.** 3.5.0 moved the `kotlin-scripting-jsr223` runtime dependency to Kotlin 2.4.21, whose JSR-223 engine (rebuilt on the K2 REPL in 2.4.20) keeps every script state's compiler environment reachable — about 27 MB each, measured in a plain `JavaExec` with no coverage agent, so this is not the Kover artifact behind #128. The script pools start a new state for every evaluation, so heap grew with each Kotlin challenge a server computed, and `readingbat-java-content`'s `ContentTests` ran out of a 2 GB heap partway through its Kotlin sweep. 2.4.10 holds the same workload flat. The dependency now declares `strictly 2.4.10` (the new `kotlin-scripting` catalog version), which is published, so it also overrides the 2.4.21 that common-utils' `script-utils-kotlin` asks for, and consumers get it with no pin of their own. The project itself still builds with Kotlin 2.4.21. Lift the pin once a Kotlin release frees the state

### Dependencies

- Gradle 9.8.1 → 9.8.2
- common-utils 5.1.1 → 5.2.0
- Exposed 1.5.1 → 1.6.0
- Ktor 3.6.0 → 3.6.1
- Flyway 13.10.0 → 13.12.0
- Prometheus Java client 1.9.0 → 1.10.0
- prometheus-proxy 4.3.0 → 4.4.1
- kotlinx-serialization 1.11.0 → 1.12.0
- Resend 4.28.0 → 4.29.0
- Cloud SQL socket factory 1.30.1 → 1.30.2
- Kotest 6.2.5 → 6.2.6, Playwright 1.63.0 → 1.64.0
- Testcontainers 1.21.4 → 2.0.5 (`org.testcontainers:postgresql` → `org.testcontainers:testcontainers-postgresql`)
- versions plugin 0.66.0 → 0.67.0
- GitHub Actions: setup-java 6.0.1 → 6.1.0, setup-python 7.0.0 → 7.1.0, zizmor-action 0.6.4 → 0.8.0
- Website: zensical 0.0.70 → 0.0.74 (which adds zensical-ui), deepmerge 3.0.1 → 4.0.0, pymdown-extensions 12.2 → 12.3, Markdown 3.11 → 3.11.2

## [3.5.0] - 2026-10-12

A monitoring and maintenance release. The server now exports JVM heap, GC, thread, and class-loading metrics, and reports at startup whether an `OutOfMemoryError` will leave a heap dump behind — until now the only memory signal it produced was the OOM itself, and afterwards there was nothing to explain it. Metrics also move to the Prometheus Java client 1.x, which common-utils 5 and prometheus-proxy 4.2 require. The CI workflows are hardened too: zizmor audits them, every action is pinned to a commit SHA that Dependabot keeps current, and CodeQL moves to code scanning's default setup.

No configuration is required, though enabling heap dumps in production is recommended (see Added). The public `Metrics` properties are now Prometheus 1.x types, which is source-breaking for anything that records to them from outside the library: `labels(...)` becomes `labelValues(...)`.

### Added

- **JVM metrics.** `Metrics.init` registers the Prometheus JVM collectors, so heap, GC, thread, and class-loading state is scrapeable (on `:8083/metrics` by default) alongside the application metrics. Heap that fails to fall back after a GC is the symptom to alert on (`jvm_memory_used_bytes{area="heap"}`). `JvmMetricsTest` asserts the collectors are present in the registry that is actually served, not merely registered somewhere
- **Heap-dump reporting at startup.** `ReadingBatServer` logs whether the JVM will write a heap dump on `OutOfMemoryError`, and warns when it will not. The flags are set by whoever launches the JVM, so the log line is the difference between setting an env var and knowing it took effect. Enable with `JAVA_TOOL_OPTIONS="-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<dir>"`, pointing at a volume that outlives the process — a container restart otherwise takes the dump with it
- Local runs capture a heap dump on OOM: `./gradlew run` and `make uber` write it to `build/`
- **zizmor audits the GitHub Actions workflows.** `make zizmor` runs it locally (with online audits when `GH_TOKEN` or the gh CLI supplies a token), and a new `zizmor` workflow runs it on pushes, pull requests, and weekly — the schedule because online audits such as known-vulnerable-actions change with published advisories, not with this repo. Findings are uploaded to code scanning as SARIF, so they appear in the Security tab and as PR annotations without failing the job; a code scanning merge-protection ruleset can make them blocking
- **Dependabot keeps the pinned action SHAs current.** A SHA never moves on its own, so `.github/dependabot.yml` bumps each pin together with its `# vX.Y.Z` comment: weekly, as one grouped PR, after a 7-day cooldown so a compromised or yanked release is likely caught before adoption (security updates skip the cooldown)

### Changed

- **Metrics use the Prometheus Java client 1.x** (`io.prometheus.metrics.*`). common-utils 5 and prometheus-proxy 4.2 moved to it, and common-utils' `MetricsService` now serves `PrometheusRegistry.defaultRegistry` — so a collector registered in the old 0.x `CollectorRegistry` still compiles and runs, but is never scraped. That is exactly what would have happened to the new JVM collectors had `DefaultExports.initialize()` been kept; they are registered with `JvmMetrics.builder().register()` instead. The 30 recording sites moved from `labels(...)` to `labelValues(...)`, and `server_start_time_seconds` is now set explicitly because 1.x dropped `setToCurrentTime()`
- JVM metrics carry their 1.x names — `jvm_memory_used_bytes` and `jvm_classes_currently_loaded`, not the 0.x `jvm_memory_bytes_used` and `jvm_classes_loaded` that most published dashboards and alert examples still use
- The explicit `simpleclient` and `simpleclient_hotspot` dependencies are replaced by `prometheus-metrics-instrumentation-jvm`
- `Challenge` passes file-system content paths relative to the source root. Since common-utils 4.x, `FileSystemSource.file(path)` resolves against `pathPrefix` itself, so the existing call — which prepended `pathPrefix` as well — doubled it on the upgrade. That is invisible for a `"./"` root and fatal for `"../"`, which is where the Python test content lives
- `make versions` lists only the dependencies that are behind, any it could not check, and a pending Gradle update, in place of the versions plugin's full report, which listed every up-to-date dependency first. `make versions-all` still prints that full report. Both now run the root project's `dependencyUpdates` alone: it already checks every module's configurations, and the unqualified task printed the same report three times, once per project
- Documentation: `CLAUDE.md` records the `FileSystemSource.file()` path contract and the Prometheus 1.x registry rule, and warns against measuring memory inside a test task — Kover's coverage agent holds a strong reference to every classloader it sees, so script evaluation appears to leak ~1 MB per Kotlin eval under `./gradlew test` and does not leak at all in production (#128). It also gains a Docs Site section on naming zensical extensions. `README.md` and the configuration docs cover `JAVA_TOOL_OPTIONS`; `README.md` and the server docs describe the JVM metrics, the startup heap-dump report, and local-run dumps to `build/`, and the feature lists in `README.md` and on the docs home page now include monitoring. `llms.txt` picks up the same facts and the new toolchain versions, and corrects the catalog key it names (`gradle` → `gradle-wrapper`). `CLAUDE.md` and `llms.txt` also describe the zizmor audit, the Dependabot-maintained pins, why CodeQL must stay a repository setting rather than a workflow, and the `make versions` / `make versions-all` targets, which `README.md` lists alongside `make zizmor`.
- `README.md` badges: the docs build, CodeQL, and zizmor join Tests and Tailwind CSS, and a License badge is added. Kotlin, JVM, Ktor, and Gradle badges replace the unversioned `language-Kotlin` one and read their versions from `gradle/libs.versions.toml` on master, so they cannot fall behind the catalog. The static docs-link badge becomes the docs workflow badge, which still links to the site
- Bumped version to 3.5.0

### Fixed

- The KDoc on `Endpoints.STATIC_PATH` linked `[staticResources]`, which Dokka could not resolve; it now links `staticAssetRoutes`, the function that actually mounts the tree
- The docs site did not build from the project's own environment (`uv run zensical build` failed with `No module named 'material'`). `zensical.toml` named the emoji extension by its Material for MkDocs path, and zensical only remaps `material.extensions` for YAML configs, not TOML — CI passed only because its workflow also installed `mkdocs-material`. The config now names `zensical.extensions.emoji` directly, and the docs workflow installs zensical alone
- The server docs told readers to run `make cc` for a continuous build, a target removed in 3.1.5. They now give the command it ran, `./gradlew build --continuous -x test`

### Security

- **The existing workflows pass zizmor.** It found 27 issues across them; all are fixed. Every action is pinned to a full commit SHA with its tag in a trailing comment, each checked against the commit its tag resolves to. `actions/checkout` sets `persist-credentials: false`, so the job token is not left in `.git/config` for later steps. The Tests and Tailwind CSS workflows declare `permissions: contents: read` instead of inheriting the repository default
- **CodeQL runs as code scanning's default setup.** The CodeQL workflow had been disabled by GitHub for inactivity since 2023 and still pinned `github/codeql-action@v2`, which is affected by GHSA-vqf5-2xx6-9wfm and has no patched release. It is deleted, and GitHub's default setup now analyzes Actions, Java/Kotlin, and Python on pushes, pull requests, and a weekly schedule — with no workflow file to keep current

### Dependencies

- Gradle 9.7.1 → 9.8.1
- Kotlin 2.4.10 → 2.4.21
- common-utils 3.2.2 → 5.1.1
- prometheus-proxy 4.0.1 → 4.3.0
- Prometheus Java client 0.16.0 → 1.9.0 (`io.prometheus:simpleclient*` → `io.prometheus:prometheus-metrics-*`)
- Exposed 1.5.0 → 1.5.1
- Flyway 13.7.0 → 13.10.0
- PostgreSQL driver 42.7.13 → 42.7.14
- Resend 4.26.0 → 4.28.0
- Cloud SQL socket factory 1.30.0 → 1.30.1
- Kover 0.9.9 → 0.9.11, kotlinter 5.6.0 → 5.7.0, buildconfig 6.1.1 → 6.1.2, versions plugin 0.64.0 → 0.66.0
- GitHub Actions (now pinned to commit SHAs): checkout v4/v6 → v7.0.1, setup-java v4/v5 → v6.0.1, setup-gradle v4/v6 → v6.4.0, setup-python v6 → v7.0.0, upload-pages-artifact v4 → v5.0.0, codecov-action v5 → v7.1.1
- Website: zensical 0.0.63 → 0.0.70, pymdown-extensions 12.0.1 → 12.2, Markdown 3.10.3 → 3.11, MarkupSafe 3.0.3 → 3.0.4, tomli 2.4.1 → 2.5.0

## [3.4.0] - 2026-09-21

A rendering-correctness and maintenance release, with one breaking API change. The language tabs did not read as tabs in Safari — the selected tab left a hairline exactly where the divider was supposed to disappear — and the divider itself stopped short of both screen edges while the page quietly scrolled sideways. All three are fixed, the tab strip is now inset from the page edge, and the geometry is guarded by the suite's first WebKit-based tests.

The release also stops depending on a CDN for static assets. Every image, icon, and Prism file the app references was already packaged in the jar, but `Endpoints.STATIC_ROOT` was an absolute CDN URL, which meant the route meant to serve them mounted at an unreachable path — so the app served none of them. They are now served from the jar, with the CDN available as a configuration override. **`Endpoints.STATIC_ROOT` has been removed**; see Removed below.

### Fixed

- **The selected language tab left a hairline in WebKit.** The folder-tab effect works by having the selected tab paint its white background over the 1px divider below the strip, nudged into place with `#selected { position: relative; top: 1px }`. That only lands correctly if the tab's painted box ends exactly where the divider begins. `nav li` was `display: inline`, and an inline box is only as tall as the font's ascent plus descent — which Blink rounds to whole pixels (bottom 159, divider 158–159, exact cover) and WebKit leaves fractional (bottom **159.64**, divider **159–160**). The surviving 0.36px is ~0.7 device pixels at 2×: a line that looks thinner but never disappears. The tabs are now bottom-aligned inline-blocks, whose box ends at the line box bottom — where the divider starts — in every engine
- **The divider below the tab strip stopped 8px short of each screen edge.** It is a block inside `<body>`, which carries an 8px margin. It now carries `-mx-2` to cancel that gutter and spans the viewport exactly
- **Static assets were unreachable from the app.** `staticResources(STATIC_ROOT, "static")` mounts the classpath `static` package *at whatever `STATIC_ROOT` is*, and that constant became an absolute CDN URL in 1.3.0 — so the route has registered an unreachable path for eight releases and `https://www.readingbat.com/static/white-check.jpg` returned the HTML not-found page. Nothing noticed because that page answers **200**, exactly like a real asset. The tree now mounts at `/static` via a shared `staticAssetRoutes()` used by both the server and the Kotest test module, so the two cannot drift again
- **`site.webmanifest` pointed its icons at the wrong place.** The srcs were root-relative (`/android-chrome-192x192.png`) while the files live under `icons/`, so they 404'd from the app and were already broken on the CDN (403 at its root). They are now relative, resolving against the manifest's own URL under any prefix. The empty `name`/`short_name`, which made the manifest invalid, are filled in
- **Images were being compressed.** `deflate` declared its own condition (`minimumSize`), and Ktor applies its default content-type exclusions only when neither the plugin nor the encoder declares any — so deflate opted itself out of the image/video/audio exclusions entirely. At priority 10.0 it also outranked gzip, so essentially every response, PNGs and JPEGs included, went through it. Conditions moved to the plugin level and `deflate` dropped to 0.9
- **The page scrolled sideways by 23px.** The tab-strip container carried `min-w-screen` (`min-width: 100vw`), and `100vw` includes the scrollbar — 1665px inside a 1650px viewport, so `scrollWidth` (1673) exceeded `clientWidth` (1650). Beyond the stray scrollbar, this also undid the fix above: scroll right and the full-width divider ran out again. Removed; the strip's natural width is identical

### Added

- `STATIC_URL_PREFIX` (env var, or `readingbat.site.staticUrlPrefix`) sets the URL prefix pages emit for static assets. It defaults to `/static` — served from the jar — and accepts a CDN origin to restore the previous behavior without a rebuild. Route registration never uses it, so a CDN-configured deployment still serves the files itself
- `StaticAssetServingTest` and `StaticAssetsTest`. The serving spec checks two things that are not the same and had both gone unchecked: that every file packaged under `static/` is served as itself (asserting content type and byte length, since status cannot distinguish an asset from the not-found page), and that every `/static` URL the pages actually emit resolves — the latter being what would have caught this bug, since the route was fine and the emitted URL was not
- Static assets are served with a one-year `max-age` and an ETag, and `ConditionalHeaders` is installed so those become real 304s. Safe only because every emitted URL now carries `?v=<version>`: the filenames are not content-hashed, so without it a replaced image would sit behind warm caches with no way to invalidate it
- `PlaywrightTabsTest`, four geometric regression tests that run in **both Chromium and WebKit**: the selected tab's painted box must reach past the divider's bottom edge, and the divider must start at 0, end at the viewport width, and leave the document with no horizontal overflow. The spec launches both engines deliberately — the hairline was invisible to Chromium at every font size probed, so a Chromium-only test could not have caught it. These are the first WebKit tests in the suite

### Changed

- The language tab strip is inset 37px from the left — one tab gap (the 25px + 6px margins plus the ~5.6px word space between two inline-block tabs) — so the first tab is spaced from the page edge the way the tabs are spaced from each other
- `.gitattributes` now sets `* text=auto` so the index normalizes to LF, and drops the `binary` attribute from `gradlew` and `*.bat`, which had been suppressing both diffs and the `eol` conversion those same lines requested. `gradlew.bat` is re-normalized to CRLF as a result (82 lines, no content change). The generated `static/tailwind.css` is marked `linguist-generated` and the vendored `static/prism/**` `linguist-vendored`, so GitHub collapses them in diffs
- Static assets are served from the jar by default; the CDN is now a deployment option rather than a dependency
- `Vary: Accept-Encoding` is now sent. Ktor's Compression plugin emits no `Vary` of its own, and static responses are `Cache-Control: public`, so without it a shared cache could hand a compressed representation to a client that never negotiated one
- Dropped the `excludePrefix` from the HTTPS redirect: it compared a request path against a CDN URL and so had never matched. The assets are same-origin now, and exempting them from the redirect would only invite mixed content
- Documentation: `CLAUDE.md` gains a Static Assets section (build URLs with `StaticAssets.urlOf`, and a missing asset answers 200 so checks must assert content type, not status) plus the two rendering lessons — never rest a pixel-exact effect on an inline box, and `100vw` includes the scrollbar. `README.md`, `llms.txt`, and the configuration docs cover `STATIC_URL_PREFIX`. Also corrects `TestData.kt`'s path in `CLAUDE.md`, which omitted the `com/readingbat/` package directory
- `DESIGN.md` records the tab geometry as design rules: why the tabs must be bottom-aligned inline-blocks, why the rule runs full-bleed, and the 37px inset
- Bumped version to 3.4.0

### Removed

- **`Endpoints.STATIC_ROOT`.** It conflated two different things — the path the static tree mounts at and the URL prefix pages emit — which is what made the route unreachable. Replaced by `Endpoints.STATIC_PATH` (always the local route path `/static`) and the `STATIC_URL_PREFIX` property (the emitted prefix). This is a source-breaking change for anything compiled against the published artifact; the constant was deleted rather than redefined so that call sites fail loudly instead of silently changing meaning, which is how the original bug shipped

### Dependencies

- Gradle 9.6.1 → 9.7.1
- Ktor 3.5.2 → 3.6.0
- Exposed 1.3.1 → 1.5.0
- Flyway 13.1.0 → 13.7.0
- Kotest 6.2.3 → 6.2.5
- Playwright 1.61.0 → 1.63.0
- Cloud SQL socket factory 1.29.0 → 1.30.0
- Resend 4.13.0 → 4.26.0
- prometheus-proxy 4.0.0 → 4.0.1
- detekt 2.0.0-alpha.5 → 2.0.0-alpha.6, buildconfig 6.0.10 → 6.1.1, versions plugin 0.57.0 → 0.64.0
- Website: zensical 0.0.52 → 0.0.63, pymdown-extensions 11.0.1 → 12.0.1, Pygments 2.20.0 → 2.21.0, deepmerge 2.1.0 → 3.0.1, click 8.4.2 → 8.5.0

## [3.3.1] - 2026-08-01

An accessibility, performance, and maintenance release. The headline fix is that answer grading was communicated by fill color alone and was never announced to assistive technology — it now carries text and a live region. Also lands image-weight reductions, a design-system record, a stale-artifact guard in CI, and a dependency refresh. No configuration or upgrade steps are required; this is a drop-in bump from 3.3.0.

### Fixed

- **Answer grading was inaccessible.** `checkAnswers` painted each result cell green or red and did nothing else, so a screen-reader user received no result at all and a colorblind user was left comparing two fills that measure **1.36:1** against each other — far below the 3:1 WCAG 2.1 AA non-text minimum, and a 1.4.1 (Use of Color) failure. Result cells now carry `✓ correct` / `✗ try again` text, and the status cell is a `role="status"` / `aria-live="polite"` region announcing `N of M correct.`
- Answer inputs had no accessible name; each now carries `aria-label="Return value for <invocation>"`
- Like/dislike controls had no accessible name, and their images were announced as content; the buttons now carry aria-labels and the images `alt=""`
- The sign-in modal's close control was a `span` with an `onClick`, so it was unreachable by keyboard; it is now a real `button` with `aria-label="Close sign-in dialog"` sized 28×28
- Pass/fail colors met contrast as fills but not as text. Added `rb-correct-text` (`#3E862E`) and `rb-wrong-text` (`#ED0000`) as separate text tokens, and darkened `rb-header` to `#337E9C` for AA at its rendered size
- `HEADER_COLOR` was emitted as an inline style on the same elements that already carried `text-rb-header`, so the inline value won and re-toning the token alone would have been a silent no-op. The constant and all 13 call sites are gone
- Link hover was `color: red`, colliding with the wrongness signal; it is now an underline
- The like/dislike and admin spinners used `fa-spin`, but Font Awesome is not loaded on those pages, so they never rendered. Replaced with a CSS `.rb-spinner` that honors `prefers-reduced-motion`
- The page wordmark is now an `h1`, the language nav carries `aria-label="Languages"`, and pages emit `<meta charset>` and a viewport tag
- Documentation referenced a `make dbreset` target that does not exist — in `README.md` (twice), `llms.txt`, and the docs site. All now name the real Flyway targets (`dbmigrate`, `dbclean`, `dbinfo`, `dbvalidate`). `llms.txt` also claimed a `releaseDate` key that is not in `gradle.properties`

### Performance

- Resized the four like/dislike PNGs from 1600px wide to 60px — they render at 30px. **345 KB → 12 KB**
- Converted `nervous.png` / `panic.png` to JPEG. **~450 KB → ~72 KB**
- Added explicit `width`/`height` (removing layout shift) and `loading` hints at all six `img` sites

### Added

- `PRODUCT.md`, `DESIGN.md`, and `.impeccable/design.json` record the product context and the design system the accessibility work was audited against
- A `Tailwind CSS` CI workflow that regenerates the stylesheet and fails if the checked-in artifact is stale. It runs on macOS because the vendored CLI is a Mach-O arm64 binary and the Gradle wiring only regenerates on macOS — which is how the artifact went stale in the first place
- `make check-site` / `make upgrade-site` / `make clean-docs` for managing the website dependencies

### Changed

- Regenerated `static/tailwind.css`, which had drifted from its source: the accessibility pass deleted rules and utility classes, but the minified artifact was never rebuilt, so it still carried CSS for classes nothing emits (80,540 → 78,905 bytes)
- Trimmed 57 lines of codebase-derivable content from `CLAUDE.md` (9,935 → 6,538 chars). Two of the removed lines were also wrong: a `make dbreset` target that does not exist, and a common-utils version that had drifted from the catalog
- The versions plugin is now applied by its catalog id rather than a hardcoded legacy string, matching how the Kotlin, Kotlinter, detekt, and Kover plugin ids are already derived — the catalog id change alone had left the deprecation warning in place
- Bumped version to 3.3.1

### Dependencies

- Ktor 3.5.1 → 3.5.2
- Flyway 13.0.0 → 13.1.0
- common-utils 3.2.1 → 3.2.2
- versions plugin 0.54.0 → 0.57.0 (id `com.github.ben-manes.versions` → `io.github.ben-manes.versions`)
- zensical 3.10.2 → 3.10.3, markdown 0.0.51 → 0.0.52 (website)

## [3.3.0] - 2026-07-26

A modernization + maintenance release. Adopts Kotlin's experimental collection-literal syntax across the codebase, refreshes dependencies (including major-version bumps to Flyway 13, prometheus-proxy 4.0, and common-utils 3.x), and lands a few code-quality cleanups. No configuration or upgrade steps are required — `./gradlew check` is green against the new toolchain.

### Changed

- Adopted Kotlin collection literals (an experimental 2.4 feature, enabled via the `-Xcollection-literals` compiler flag in `configureKotlin()`). 191 call sites across `src` and `test` were converted: `emptyList()` → `[]`, `listOf(...)` → `[...]`, and `mutableListOf(...)` → `[...]` with an explicit `MutableList<T>` type added to the declaration so mutability is never inferred away. The flag applies to project sources only — the JSR-223 script engine that evaluates content DSL files at runtime is unaffected, so DSL content keeps using `listOf()`/`mutableListOf()`
- Moved the Dokka configuration into a root-level `configureDokka()` helper and `configureVersions()` into an `allprojects {}` block in the root `build.gradle.kts`
- Removed redundant imports of symbols defined within a file's own object/companion (`Property.kt`, `ConfigureOAuth.kt`, `GeoInfo.kt`, `ReadingBatServer.kt`, `AdminRoutes.kt`)
- Simplified an early-return conditional in `Intercepts.isBrowsableContentPath` (`if (x) return true; return y` → `return x || y`, behavior-preserving)
- Bumped version to 3.3.0

### Fixed

- Resolved the unresolved `[initProperties]` KDoc link in `ContentDsl.kt` — it referenced a `Property` companion member not in scope, so Dokka couldn't resolve it and it rendered as plain text. Now uses the fully-qualified custom-link-text form, and Dokka module generation is warning-free

### Dependencies

- Kotlin 2.4.0 → 2.4.10
- common-utils 2.9.3 → 3.2.1
- prometheus-proxy 3.2.0 → 4.0.0
- Flyway 12.10.0 → 13.0.0
- Kotest 6.2.1 → 6.2.3
- Logback 1.5.18 → 1.5.38
- PostgreSQL driver 42.7.12 → 42.7.13
- Cloud SQL socket factory 1.28.6 → 1.29.0
- Kotlinter 5.5.0 → 5.6.0
- Kover 0.9.8 → 0.9.9

## [3.2.1] - 2026-07-03

A maintenance release: a Gradle 9.6.1 upgrade, a routine dependency refresh, and two build/test polish items. No functional changes to the running server.

### Changed

- Reworked the `configureVersions()` pre-release filter in the root `build.gradle.kts`: a candidate is now rejected only when the *current* version is stable, so dependencies intentionally tracked on a pre-release line (e.g. the detekt 2.0 alpha) still surface newer pre-releases. The qualifier regex now matches both dash-style (`-alpha`) and dot-style (Netty's `.Beta1`) suffixes while leaving stable classifiers like `-jre` / `.Final` / `-macos` alone
- Marked the `dependencyUpdates` task incompatible with the configuration cache so `make versions` no longer trips the cache
- `TestSupport.forEachAnswer` now accepts a `suspend` block, matching the suspend `functionInfo()` call site introduced in 3.2.0
- Bumped version to 3.2.1

### Dependencies

- Gradle wrapper 9.5.1 → 9.6.1
- common-utils 2.9.2 → 2.9.3
- Ktor 3.5.0 → 3.5.1
- Exposed 1.3.0 → 1.3.1
- Kotest 6.2.0 → 6.2.1
- Flyway 12.8.1 → 12.10.0
- PostgreSQL driver 42.7.11 → 42.7.12
- Google Cloud SQL socket factory 1.28.4 → 1.28.6
- Playwright 1.60.0 → 1.61.0
- detekt 2.0.0-alpha.4 → 2.0.0-alpha.5
- Vanniktech maven-publish 0.36.0 → 0.37.0

## [3.2.0] - 2026-06-15

A security-hardening release. A multi-agent security review surfaced 48 confirmed findings (7 high, 19 medium, 22 low); all 48 are addressed here, alongside the build/tooling cleanup below.

### Security

- Signed and encrypted all three session cookies (browser session, auth principal, OAuth return URL) with `SessionTransportTransformerEncrypt` (AES-128 + HMAC-SHA256). Previously the cookies were unsigned plaintext, so the `userId` could be forged for a trivial authentication bypass and full admin takeover
- Introduced a required `SESSION_SECRET` in production: the server refuses to start without it. It must be shared across all nodes; rotating it invalidates existing cookies. Generate with `openssl rand -hex 32`
- Enforced class-ownership authorization on teacher class-management actions via `ownsClass()`, closing an IDOR that let any teacher modify any class (including remove-from-class)
- Eliminated server-side code injection (RCE): Python/Kotlin answer comparison no longer interpolates the user response into an evaluated script — list/array answers are parsed and compared directly
- Fixed stored XSS in the teacher dashboard: student answers streamed over WebSockets are now HTML-escaped before rendering
- Fixed JS injection via the student full name in the remove-from-class `confirm()` handler and the other user-prefs `onSubmit` handlers (escaped with `escapeEcmaScript`)
- Enforced rate limiting with a global per-IP limiter (the RateLimit plugin was installed but never applied)
- Rotate the browser session cookie on login to prevent session fixation
- Require a verified email for both Google and GitHub OAuth logins; GitHub no longer creates blank-email user accounts
- Mask secrets in logs instead of revealing 75% of their characters
- Require admin access to subscribe to the operational logging WebSocket

### Fixed

- Bounded the answer-check loop by the challenge's invocation count, so an attacker-supplied response count can no longer trigger an `IndexOutOfBoundsException`
- Startup no longer crashes when an integer environment variable holds a non-numeric value
- WebSocket reliability: fixed concurrent-modification crashes in the ping/clock pinger loops, replaced the single shared dispatcher that head-of-line-blocked all clients, and collapsed N+1 blocking JDBC calls in WS coroutines; the answer-dashboard flow now drops the oldest message under backpressure instead of suspending the answer-submit handler
- DSL parser fixes: nested-brace handling in `convertToKotlinScript`, and source-line ordering in `extractJavaInvocations` (invocations now align with computed answers)
- `extractJavaFunction` reports a named "malformed challenge" error instead of an opaque crash when source has fewer than two `static` declarations
- Geo cache: short-circuits the DB on a cached hit, no longer serializes all lookups behind a global mutex, no longer caches transient failures permanently, and is now size-bounded (LRU)
- Fixed a dir-contents cache key mismatch that caused a permanent miss plus a leak
- Fixed an enrollment-rollback desync, an OAuth-link insert race (now an upsert), and a blocking fetch performed under a `computeIfAbsent` lock
- Quote-aware parsing of Python list answers so elements containing commas are no longer split and corrupted
- Background content-load failures are logged (with the failing source) instead of leaving the server permanently "not ready"
- Coalesced the request-logging path into a single transaction (was 3–4 transactions per request)

### Changed

- `Challenge.functionInfo()` is now `suspend`: the blocking JSR-223 script eval no longer bridges through `runBlocking` inside request/WS coroutines and runs on `Dispatchers.IO` (depends on the suspend-block `respondWith` in common-utils 2.9.2)
- Bounded the per-user answer-queue channels with a fixed-size worker pool keyed by user id (was an unbounded map of channels/coroutines)
- Per-property initialization tracking so the config "not initialized" error reflects the specific property
- Converted `upsert()` calls to Exposed's native `upsert()` and dropped the local upsert overload
- Deduplicated repeated `fetchClassTeacherId()` lookups in the class/student authorization paths and removed dead code (the `repo` getter guard, an unused content-root sentinel)
- Extracted shared WebSocket client JS (origin rewrite + summary `onmessage`) into `PageUtils`, and split `displayStudentProgress` into a data pass and a render pass
- Deduplicated the `/oauth` URL literal: introduced `Endpoints.OAUTH_PREFIX` and derived `OAUTH_LOGIN_*` / `OAUTH_CALLBACK_*` from it; `Intercepts.publicPrefixes` now references `OAUTH_PREFIX` instead of a duplicated string
- Trimmed redundant `"/static/"` entries from `publicPrefixes` and `readinessAllowedPrefixes` (already covered by `"/$STATIC/"`)
- Removed the unused `"/css.css"` entry from `Intercepts.publicPaths`
- Centralized toolchain versions in `gradle/libs.versions.toml`: added `gradle` and `jvm` keys so the version catalog is the single source of truth. The root `build.gradle.kts` now reads the JVM target from `libs.versions.jvm`, and the Makefile derives `GRADLE_VERSION` from `libs.versions.toml` so `make upgrade-wrapper` stays in sync with the catalog
- Extracted repeated string literals in the root `build.gradle.kts` into named `val`s (module paths, repo URL, SCM path, project name, secrets-env input key, JVM target)
- Migrated detekt from `io.gitlab.arturbosch.detekt` 1.23.8 to `dev.detekt` 2.0.0-alpha.3: updated plugin id and imports, switched the report block to `checkstyle.required` / `markdown.required`, dropped the obsolete top-level `build:` block from `config/detekt/detekt.yml`, and renamed `LongParameterList.functionThreshold` / `constructorThreshold` to `allowedFunctionParameters` / `allowedConstructorParameters`
- Applied the `kotlin.serialization` plugin to `readingbat-core/build.gradle.kts` via the catalog alias (root declares it `apply false`); the subproject already pulled in the `serialization` runtime dependency, this wires the compiler plugin so adapters generate correctly
- `make lint` now runs `lintKotlinMain`, `lintKotlinTest`, and `detekt` in a single Gradle invocation instead of invoking detekt twice via a prerequisite target
- Quoted `$GPG_SIGNING_KEY_ID` in the Makefile `GPG_ENV` block so a key id containing spaces or shell metacharacters can't break the export
- Bumped version to 3.2.0

### Added

- `codecov.yml` with project/patch status checks, ignore rules for build/generated/test sources, and `server` / `dsl` / `pages` / `common` components for per-area coverage visibility
- Self-documenting `make help` target that lists all public targets with their `## description` annotations; `default` now invokes `help` so a bare `make` prints the index
- `scripts/coverage_packages.py` — extracted the inline Python in `make coverage-packages` into a standalone script for readability and reuse
- Makefile private helper targets (`_check-gpg-env`, `_require-version`, `_require-gradle-version`) replacing inline `ifeq` error guards; publish targets now declare them as prerequisites

### Dependencies

- common-utils → 2.9.2 (suspend-block `respondWith`/`redirectTo`, native Exposed `upsert`, fixed upsert conflict indexes)
- detekt 2.0.0-alpha.3 → 2.0.0-alpha.4
- HikariCP 7.0.2 → 7.1.0
- Kotest 6.1.11 → 6.2.0
- prometheus-proxy 3.1.1 → 3.2.0

## [3.1.8] - 2026-05-04

### Changed

- Readiness interceptor now responds with `200 OK` instead of `503 Service Unavailable` so DigitalOcean's edge router does not substitute its own error body for the `ContentLoadingPage`. The page's meta-refresh and the `Retry-After` header still drive client retries
- Added `Cache-Control: no-store` to the loading-page response so proxies and browsers don't cache it past the loading window
- `ContentReadinessInterceptorTest` updated to assert the new `200` status and `Cache-Control` header
- Documented the recommended DigitalOcean App Platform health-check path (`/ping`) in `docs/digitalocean-notes.txt`
- Bumped version to 3.1.8

## [3.1.7] - 2026-05-04

### Changed

- `Application.module()` no longer blocks on `readContentDsl(...)`. The DSL load runs on `Dispatchers.IO` so the Ktor engine starts serving immediately and platform health checks (`/ping`) are reachable during cold starts
- New `Plugins`-phase interceptor in `Intercepts.kt` returns `503 Service Unavailable` + `Retry-After` and a cached `ContentLoadingPage` for any user-facing path until the first DSL load completes; `/ping`, `/static/*`, favicon, and robots stay available
- Replaced the one-shot `STARTUP_DELAY_SECS` warning with a 10-second polling loop that logs `Content not loaded after Ns` until the load finishes
- `ContentLoadingPage` HTML built once via `by lazy`; the meta-refresh interval and the `Retry-After` header share a single `RETRY_AFTER_SECS` constant
- `ReadingBatServer.contentReadCount` is now `private`; readers use `isContentReady: Boolean` (interceptor + warning loop) and `contentLoadCount: Int` (admin diagnostics page); `markContentLoaded()` encapsulates the increment
- Reverted the separate `healthRoutes` registration introduced in 3.1.6 — `/ping` is back inside `adminRoutes` because the new readiness gate makes the early registration unnecessary
- Bumped version to 3.1.7

### Added

- `ContentLoadingPageTest` covering the `RETRY_AFTER_SECS` constant, rendered HTML markers, and the by-lazy cache invariant
- `ContentReadinessInterceptorTest` exercising the gate end-to-end: 503 + `Retry-After` + loading body for blocked paths, allowlisted `/ping` and `/static/*` pass-through, and post-`markContentLoaded()` request flow
- `clean-all` Makefile target that runs `clean` + `clean-docs` and removes per-project `.gradle` caches

### Removed

- `Property.STARTUP_DELAY_SECS` and the matching `startupMaxDelaySecs` keys from `application-test.conf` and `application-travis.conf`

## [3.1.6] - 2026-05-03

### Changed

- Health/liveness route (`/ping`) split out of `adminRoutes` into a new `healthRoutes` and registered in `Application.module()` before `readContentDsl(...)`, so probes succeed while GitHub-backed content is still loading
- `TestSupport` updated to mirror the new health route registration order
- `releaseDate` resolution in `readingbat-core/build.gradle.kts` softened: falls back to today's date when the gradle property is absent or blank instead of erroring
- Removed now-redundant `releaseDate` from `gradle.properties`
- Hoisted `DokkaExtension` import and added explicit types in `readingbat-core/build.gradle.kts` for clarity
- Bumped Kover to 0.9.8
- Bumped version to 3.1.6

## [3.1.5] - 2026-05-03

### Changed

- Upgraded Gradle wrapper to 9.5.0 and `foojay-resolver-convention` to 1.0.0
- Enabled `org.gradle.configuration-cache=true` and `org.gradle.parallel=true`
- Moved `group`, `version`, and `releaseDate` from `build.gradle.kts` into `gradle.properties` as the source of truth (`-PoverrideVersion=...` overrides on the CLI)
- Consolidated the two `subprojects {}` blocks and inlined the kover plugin application
- Replaced ad-hoc secrets loading with a `ValueSource` registered as a task input on `Test`/`JavaExec`, so config-cache and up-to-date checks invalidate on `secrets/secrets.env` changes
- Tightened `dependencyUpdates` unstable-version detection with an anchored regex
- Restored lazy `provider { project.description }` so subproject POMs publish a non-empty `<description>`
- Restored `mustRunAfter("clean")` on `build` to keep `clean build` safe under parallel execution
- Use assignment form `mainClass = "TestMain"` and modern `tasks.named("build")` for the `stage` Heroku task
- Bumped dependencies: `prometheus-proxy` 3.1.1, `common-utils` 2.8.2, `flyway` 12.5.0, `postgres` 42.7.11, `versions` plugin 0.54.0
- Catalog: introduced a `kotest` bundle, factored out `flyway-core`/`flyway-postgres`, renamed `java-scripting` version key to `java-scriptengine` to match the artifact, restored kebab-case `simple-client` alias
- `dependencyUpdates` now invoked with `--no-parallel`
- Bumped version to 3.1.5

### Added

- `org.jetbrains.kotlinx.kover` 0.9.1 plugin with aggregated coverage reports at the root project
- CI step running `koverXmlReport` and uploading coverage to Codecov via `codecov-action@v5`
- `make coverage`, `make coverage-html`, and `make coverage-verify` targets

### Removed

- Unused `kotlin-css` dependency from the version catalog
- `useMavenLocal` flag and corresponding `mavenLocal()` repository declarations
- `local-build` Makefile target and the inline `-PreleaseDate=...` flag (now read from `gradle.properties`)
- `cc` Makefile target

## [3.1.4] - 2026-04-25

### Changed

- Centralized repository declarations in `settings.gradle.kts` (`FAIL_ON_PROJECT_REPOS`)
- Refactored root `build.gradle.kts` to scope Kotlin/publishing/lint/test config per-subproject via helpers
- Bumped dependencies: Kotlin 2.3.21, Ktor 3.4.3, Exposed 1.2.0, Kotest 6.1.11, Kotlinter 5.4.2, Dokka 2.2.0, Postgres 42.7.10, Hikari 7.0.2, Flyway 12.4.0, Playwright 1.59.0, common-utils 2.8.1, plus other minor bumps
- Cleaned up unused libraries from the version catalog
- Bumped version to 3.1.4

### Added

- Playwright-based browser tests (`PlaywrightAuthTest`, `PlaywrightEndpointTest`) replacing legacy Cypress specs
- `.claude/skills/playwright-cli/` documentation and references for Playwright CLI workflows

### Removed

- Legacy Cypress example specs, integration tests, fixtures, and `package.json`
- Unused `EmailUtils.kt` and `Emailer.kt`

## [3.1.3] - 2026-04-12

### Changed

- Migrated Exposed ORM from Joda-Time (`exposed-jodatime`) to kotlinx-datetime (`exposed-kotlin-datetime`)
- All datetime columns now use `timestamp()` with `kotlin.time.Instant` instead of Joda `datetime()` with `DateTime`
- OAuth providers are now auto-configured based on credential availability instead of requiring production mode
- Replaced stringly-typed OAuth provider parameter with `OAuthProvider` enum moved to `common` package
- Deduplicated `queryActiveTeachingClassCode`/`queryPreviousTeacherClassCode` into shared `queryClassCode` helper
- Extracted `completeOAuthLogin` from duplicate GitHub/Google OAuth callback sequences
- Replaced like/dislike magic numbers (0/1/2) with `LikeDislike` enum
- Replaced per-enrollee UPDATE loop with bulk `inList` update in `unenrollEnrolleesClassCode`
- Replaced 6 materializing queries with COUNT queries in `deleteUser` logging
- Pre-fetched active session counts before HTML rendering in SessionsPage
- Set test configuration to non-production mode
- Bumped version to 3.1.3

### Fixed

- `extractBalancedContent` now correctly handles parentheses inside single- and double-quoted strings
- Added cache invalidation for `userIdCache` and `emailCache` in `deleteUser`
- `safeRedirectPath` now normalizes backslashes before validation, preventing potential open redirect via browser backslash-to-slash normalization

### Added

- `InstantExpr.kt` with `nowInstant()` and `instantExpr()` helpers for kotlinx-datetime migration
- `LikeDislike` enum for type-safe like/dislike state
- `OAuthProvider` enum for type-safe OAuth provider identification
- `withTestApp` test helper eliminating repeated 5-line setup boilerplate across test files
- `DateTimeMigrationTest` with 8 tests covering datetime migration
- `CodeQualityFixesTest` with 14 tests covering code quality fixes
- `for_loop1` Python challenge
- Test for parentheses inside quoted strings in `ParseUtilsTest`
- Flyway V004 migration to drop unused `salt` and `digest` columns
- Flyway V005 migration to drop unused `access_token` column from `oauth_links`
- Test coverage for backslash-based open redirect bypass in `SafeRedirectTest`

### Removed

- Joda-Time dependency (`exposed-jodatime`)
- Unused `salt` and `digest` columns from `UsersTable`
- Commented-out dead code constants in `User.companion`
- Redundant `apply true` from Gradle plugin declarations
- `.travis.yml` (obsolete CI configuration)
- Redundant `isOAuthConfigured` property and outer OAuth route guard
- Unnecessary self-imports in `ConfigureOAuth` and `ReadingBatServer`
- Plaintext `access_token` column from `OAuthLinksTable` — tokens were stored but never read back after OAuth login

## [3.1.0] - 2026-04-06

### Changed

- Renamed package from `com.github.readingbat` to `com.readingbat`
- Organized tests into subpackages
- Renamed root project for Dokka aggregation
- Upgraded Kotest to 6.1.11

### Added

- KDoc documentation across the codebase
- GitHub Actions workflows for CI tests, KDoc generation, and CodeQL analysis
- Dokka aggregation configuration for multi-module KDoc output
- GitHub community health files (CONTRIBUTING, CODE_OF_CONDUCT, etc.)

### Removed

- reCAPTCHA support

## [3.0.11] - 2026-03-30

### Changed

- Replaced SERIALIZABLE retry with per-user answer queue for concurrent answer handling
- Renamed "Caller version" to "Site version" on system configuration page
- Upgraded Ktor to 3.4.2

### Added

- OAuth fallback error handling with user-facing error messages

## [3.0.10] - 2026-03-28

### Fixed

- Serialization error on rapid answer submissions (#66)

## [3.0.9] - 2026-03-27

### Changed

- Filtered request logs to known users only (#65)

## [3.0.8] - 2026-03-27

### Changed

- Cleaned up package.json and included root in logged endpoints
- Removed commented-out code in Installs.kt

## [3.0.7] - 2026-03-27

### Added

- Playwright Java browser tests for Kotest integration

## [3.0.6] - 2026-03-26

### Changed

- Upgraded Gradle to 9.4.1
- Upgraded Kotest to 6.1.8
- Replaced Gson with kotlinx.serialization (#63)

## [3.0.5] - 2026-03-20

### Added

- CharType support for challenge return values (#62)

## [3.0.4] - 2026-03-20

### Changed

- Disabled OAuth authentication in dev mode (#61)

## [3.0.3] - 2026-03-19

- Initial tracked release

[Unreleased]: https://github.com/readingbat/readingbat-core/compare/3.10.0...develop
[3.10.0]: https://github.com/readingbat/readingbat-core/compare/3.9.0...3.10.0
[3.9.0]: https://github.com/readingbat/readingbat-core/compare/3.8.0...3.9.0
[3.8.0]: https://github.com/readingbat/readingbat-core/compare/3.7.0...3.8.0
[3.7.0]: https://github.com/readingbat/readingbat-core/compare/3.6.2...3.7.0
[3.6.2]: https://github.com/readingbat/readingbat-core/compare/3.6.1...3.6.2
[3.6.1]: https://github.com/readingbat/readingbat-core/compare/3.6.0...3.6.1
[3.6.0]: https://github.com/readingbat/readingbat-core/compare/3.5.1...3.6.0
[3.5.1]: https://github.com/readingbat/readingbat-core/compare/3.5.0...3.5.1
[3.5.0]: https://github.com/readingbat/readingbat-core/compare/3.4.0...3.5.0
[3.4.0]: https://github.com/readingbat/readingbat-core/compare/3.3.1...3.4.0
[3.3.1]: https://github.com/readingbat/readingbat-core/compare/3.3.0...3.3.1
[3.3.0]: https://github.com/readingbat/readingbat-core/compare/3.2.1...3.3.0
[3.2.1]: https://github.com/readingbat/readingbat-core/compare/3.2.0...3.2.1
[3.2.0]: https://github.com/readingbat/readingbat-core/compare/3.1.8...3.2.0
[3.1.8]: https://github.com/readingbat/readingbat-core/compare/3.1.7...3.1.8
[3.1.7]: https://github.com/readingbat/readingbat-core/compare/3.1.6...3.1.7
[3.1.6]: https://github.com/readingbat/readingbat-core/compare/3.1.5...3.1.6
[3.1.5]: https://github.com/readingbat/readingbat-core/compare/3.1.4...3.1.5
[3.1.4]: https://github.com/readingbat/readingbat-core/compare/3.1.3...3.1.4
[3.1.3]: https://github.com/readingbat/readingbat-core/compare/3.1.2...3.1.3
[3.1.0]: https://github.com/readingbat/readingbat-core/compare/3.0.11...3.1.0
[3.0.11]: https://github.com/readingbat/readingbat-core/compare/3.0.10...3.0.11
[3.0.10]: https://github.com/readingbat/readingbat-core/compare/3.0.9...3.0.10
[3.0.9]: https://github.com/readingbat/readingbat-core/compare/3.0.8...3.0.9
[3.0.8]: https://github.com/readingbat/readingbat-core/compare/3.0.7...3.0.8
[3.0.7]: https://github.com/readingbat/readingbat-core/compare/3.0.6...3.0.7
[3.0.6]: https://github.com/readingbat/readingbat-core/compare/3.0.5...3.0.6
[3.0.5]: https://github.com/readingbat/readingbat-core/compare/3.0.4...3.0.5
[3.0.4]: https://github.com/readingbat/readingbat-core/compare/3.0.3...3.0.4
[3.0.3]: https://github.com/readingbat/readingbat-core/releases/tag/3.0.3
