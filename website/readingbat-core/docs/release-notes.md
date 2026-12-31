---
icon: lucide/tag
---

# Release Notes

For the complete, commit-level history see [`CHANGELOG.md`](https://github.com/readingbat/readingbat-core/blob/master/CHANGELOG.md) in the repository.

## v3.10.0 — 2026-12-31

Security release. A crafted link to a class summary could run script in the account of the teacher who opened it, so upgrade if teachers use your site. A push that breaks a challenge no longer takes it off the site, and clearing answers deletes them.

### Upgrade

There is no new migration since 3.9.0. From an earlier version, follow the [upgrade steps for 3.9.0](#v390-2026-12-23) first.

- Group or challenge descriptions that contain HTML with Tailwind classes may look different, since the stylesheet now has only the classes that ReadingBat's own pages use.
- Code that calls `User.resetHistory` moves to `User.clearAnswers`, which takes the challenges to clear. `User.correctAnswersKey` and `User.challengeAnswersKey` are gone.
- The first start on the new version evaluates every challenge again, in the background, which takes memory, as the 3.9.0 notes describe. Stored content is served meanwhile.

### Security

- **Class summary** — the page put the group name from its link into its own script unescaped, so a crafted link could run script in the account of the teacher who opened it. It now uses only the names of groups that exist, and escapes them. Sending such a link took the class code, which every enrolled student has. Every version from 1.3.0 to 3.9.0 is affected.
- **Libraries** — three move past known vulnerabilities, one high, in github-api, and five medium. ReadingBat gives github-api only the names in your content DSL, so the high one needs a DSL file you don't trust.

### Added

- **`challenge_evaluation_failed_count`** — a metric that counts challenges the server couldn't evaluate after loading content. [Metrics](server/index.md#metrics)

### Changed

- **Broken challenges** — a push that breaks a challenge no longer takes it off the site. The rest of the push goes live, and the broken challenge keeps its old source and answers until a push fixes it. The admin page names the challenges kept in an old version. This needs stored content. A challenge with no old version has a page that says it is unavailable. [Configuration](configuration/index.md#stored-content)
- **"Clear answer history"** — deletes the answers, where it used to keep a blank one for each question.
- **"# that started"** — on a teacher's group page, counts only students who have given an answer. "Avg correct" is the average over those students, so it can go up.
- **Stylesheet** — 18 KB instead of 79 KB, or 4.5 KB instead of 17 KB compressed.

### Fixed

- **Challenges that can't be evaluated** — one no longer breaks the student and class summaries or "Clear answers" for its group. A script that never ends is run once, not on every visit, and any other failure is tried again an hour later. [Script engines](server/index.md#script-engines)
- **Confirmation prompts** — deleting a class asks first even if its description has an apostrophe, which used to delete the class at once. The prompts for clearing answers had the same problem with group and challenge names.
- **Checking answers** — no longer hangs when the login has expired or the server doesn't reply. The page asks the student to reload it and try again, and does the same for a like or dislike. Clicking like or dislike during a check no longer cancels the check.
- **Group and challenge names** — quotes or an `&` in one no longer break the challenge's page.
- **Live updates** — a teacher's group page, class summary, and student summary no longer miss their last update on a busy server.

### CI and tooling

- **`make advisories`** — checks the shipped libraries for security advisories. `make release` runs it before the build, and a workflow runs it every week.

### Dependencies

common-utils 6.1.0 → 6.2.0 · github-api 1.330 → 1.332 · Jackson 2.23.0 → 2.23.1 · okhttp 4.12.0 → 5.4.0 · ClassGraph 4.8.200 → 4.8.201 (`readingbat-kotest`)

[Full changelog: 3.9.0…3.10.0](https://github.com/readingbat/readingbat-core/compare/3.9.0...3.10.0)

## v3.9.0 — 2026-12-23

Content release. The server keeps its evaluated content in the DBMS, so a restart serves it at once, and a push to a content repo reaches the site without a restart. The `make` commands for the database work again.

### Upgrade

Run `make dbmigrate` before deploying, as the role the server signs in with, so that it owns the new `content_snapshots` table. Without the table the server still starts, but builds its content each time. If the earlier migrations were applied without Flyway, so that the database has no Flyway history, run `./gradlew flywayBaseline -Pflyway.baselineVersion=005` first. [Database commands](server/index.md#database-commands)

- With `contentCachingEnabled` and `dbmsEnabled` on, a push to an included content repo runs on the server within minutes, not at the next restart. `CONTENT_CHECK_INTERVAL_MINS=0` checks only at startup. Set `GITHUB_OAUTH` for the checks, since GitHub allows only 60 calls an hour without a token.
- The first start on each new readingbat-core version evaluates every challenge, which takes memory. Without stored content, which is the default, every start of a production server does. On readingbat.com, with 430 challenges, 1 CPU, and 2 GB, it peaked at 1.77 GB with the heap limited to 60% of memory (`-XX:MaxRAMPercentage=60`). At 75%, an earlier test reached the 2 GB limit, where a container can be killed.
- Code that calls `sysAdminRoutes` drops the second argument, and the public `ContentCaches` object is gone.

### Added

- **Stored content** — the groups, challenges, source, and answers are kept in PostgreSQL, and a restart serves them without a script engine or GitHub. With readingbat-site's 430 challenges, on 1 CPU and 2 GB, a restart served its content after 2 seconds in a test. Two starts on readingbat.com with nothing stored served content after 30 and 52 seconds, and had evaluated every challenge after 145 and 257 seconds. Once content is stored, the first start on a new version serves it at once too, and evaluates in the background. [Configuration](configuration/index.md#stored-content)
- **Content updates** — at startup and every 10 minutes, the server checks whether anything its content uses has changed, builds the new content in the background, and serves the old until the new is complete. `readingbat.content.checkIntervalMins` sets the interval, and the `content_build_failed_count` metric counts builds that fail because a `Content.kt` or a repo didn't load. A single challenge that can't be evaluated is only logged: the new content goes live, and the pages that need that challenge's answers show an error.
- **Admin pages** — show when the content was built, from which commits, and how many of its challenges have been evaluated.
- **"Check for New Content"** — a button on the system admin page that checks for changes at once, so a push doesn't have to wait for the next check.
- **`make db-start`, `db-stop`, and `db-reset`** — run a local PostgreSQL 18 database for development in a Docker container, created and migrated. [Database commands](server/index.md#database-commands)

### Changed

- **Challenge evaluation** — a production server evaluates every challenge in the background after it loads its content, so that most are ready before anyone opens them. Until it finishes, a page that needs a challenge it hasn't reached yet still waits for it. The server waits at most two minutes for a challenge's script. It can't stop one in an endless loop, which goes on using a CPU until the server exits, so restart the server after fixing such a challenge.
- **GitHub repos** — read as one archive each, instead of about seven API calls for each challenge group. Public repos can be read without credentials.
- **Admin commands** — "Reset ReadingBat Content" builds the content once, not twice. "Reset Challenges Cache", "Load All Challenges", "Delete all content in content cache", and `/admin`'s "Delete All Data" are gone, since stored content leaves them without a use.

### Fixed

- **`make dbmigrate`, `dbinfo`, `dbvalidate`, and `dbclean`** — work again, on the database that `DBMS_URL`, `DBMS_USERNAME`, and `DBMS_PASSWORD` name. `make dbclean` refuses any address but `localhost:5432`, and refuses to run while a `FLYWAY_*` variable or `flyway.*` property is set.
- **Language and group pages** — faster for signed-in users, with one query for all of a page's check marks instead of one for each challenge.
- **`sources_cache_size`** — the metric covers the challenges of included repos.

### CI and tooling

- **Tailwind CSS check** — runs on Linux, since GitHub often had no macOS runner free for it.

[Full changelog: 3.8.0…3.9.0](https://github.com/readingbat/readingbat-core/compare/3.8.0...3.9.0)

## v3.8.0 — 2026-12-20

Security and release-process release. prometheus-proxy moves to 4.11.0, whose Netty 4.2.22.Final fixes two high-rated advisories, and common-utils moves to 6.1.0 with it. The agent's stop is bounded at 5 seconds, and `forEachChallenge` failures carry their exceptions.

### Upgrade

common-utils 6.x is not binary compatible with 5.x. A project that depends on common-utils itself, as well as on readingbat-core, should move it to 6.1.0: Gradle resolves one version for both, so code compiled against 5.x can fail with `NoSuchMethodError`.

### Security

- **prometheus-proxy 4.11.0** — its Netty 4.2.22.Final fixes CVE-2026-147423 (high), a denial of service in the HTTP/2 code the embedded agent's gRPC connection runs on, along with CVE-2026-147407 (high) and CVE-2026-147405.

### Changed

- **Prometheus agent stop** — waits at most 5 seconds, not the Ktor plugin's 30, unless `prometheus-proxy.agent.stop-timeout` sets a time, so the server's drain fits in the 10 seconds Cloud Run allows after SIGTERM. [Configuration](configuration/index.md#prometheus-agent)

### Fixed

- **`forEachChallenge`** — the error it throws has the first failed challenge's exception as its cause and the rest as suppressed exceptions, so a content repo's CI shows where a challenge failed. `forEachFuncInfo` does the same. [Testing](testing/index.md#iterating-over-content)

### CI and tooling

- **Signed releases** — a release takes only pull requests whose commits the maintainer signed, and its tag is signed too.
- **`develop` branch** — pull requests go to `develop`, and `make release` fast-forwards `master` to the release, which deploys this site.
- **Codecov** — uploads sign in with GitHub's OIDC token instead of a stored one.
- **Docs workflow** — builds the site from `website/uv.lock`.
- **Test stderr** — shows in the console.
- **`.codeclimate.yml`** — removed; the project hasn't used it.

### Dependencies

prometheus-proxy and prometheus-proxy-ktor 4.8.0 → 4.11.0 · common-utils 5.5.0 → 6.1.0 · Ktor 3.6.2 → 3.6.3 · Exposed 1.6.1 → 1.6.2 · Flyway 13.13.0 → 13.15.0 · logback-classic 1.6.8 → 1.6.10 · Cloud SQL socket factory 1.31.1 → 1.31.3 · Gradle 9.9.3 → 9.9.4 · Dokka 2.3.0 → 2.3.1 · Kotest 6.2.7 → 6.3.0 · Playwright 1.65.2 → 1.66.1 · detekt 2.0.0-alpha.7 → 2.0.0-alpha.8 · kotlinter 5.7.0 → 6.0.0

[Full changelog: 3.7.0…3.8.0](https://github.com/readingbat/readingbat-core/compare/3.7.0...3.8.0)

## v3.7.0 — 2026-12-02

Monitoring and toolchain release. The Prometheus agent runs inside the server through prometheus-proxy's Ktor plugin, and Kotlin, along with the scripting runtime that evaluates the Kotlin challenges, moves to 2.5.0. Answer inputs get an edge with enough contrast to see.

### Upgrade

The agent's settings move to the `prometheus-proxy.agent` section of `application.conf`. The server no longer reads the `agent` section or `AGENT_ENABLED`, and it stops at startup while `agent.enabled` or `AGENT_ENABLED` is `true`, with a message naming the replacement:

- `agent.proxy.hostname` → `prometheus-proxy.agent.proxy`, or `PROMETHEUS_PROXY`
- `agent.consolidated` → `prometheus-proxy.agent.consolidated`
- each `agent.pathConfigs` entry → a `prometheus-proxy.agent.paths` entry

Then remove `agent.enabled` and `AGENT_ENABLED`. The server's metrics are served at `readingbat_metrics`; set `prometheus-proxy.agent.path = agent_metrics` to keep a Prometheus job on the old path. [Configuration](configuration/index.md#prometheus-agent) lists every setting. A consumer that pinned the Kotlin scripting runtime to 2.4.10 itself should drop that pin.

### Changed

- **Prometheus agent** — embedded with prometheus-proxy's Ktor plugin in place of `startAsyncAgent`. It starts once the server has started, stops as the server stops, and serves the metrics registry in-process, so the agent no longer scrapes the server's own `:8083/metrics`. Without a proxy it stays off. The System Configuration page shows whether it is off, connecting, or connected.
- **Kotlin scripting runtime** — follows Kotlin to 2.5.0, no longer pinned to 2.4.10. Kotlin 2.4.20 and 2.4.21 kept every script state reachable; 2.5.0 frees it, and `readingbat-java-content`'s `ContentTests` levels off near 600 MB after GC on a 2 GB heap, as on 2.4.10. 2.5.0's engine is slower: about 17 s against 11 s for that sweep.
- **`agent_id` metric label** — the server process's id rather than the agent's launch id, still unique per process.

### Fixed

- **Answer inputs** — edged in the Field Border token, `#767676`, at 4.5:1 against white, in place of a `border-gray-400` utility at 2.6:1, under WCAG's 3:1 for a control's boundary. `PlaywrightAnswerInputTest` guards it.

### CI and tooling

- **Kover skips the Kotlin compiler** — its coverage agent's added field broke Kotlin 2.5.0's token table, so every Kotlin script failed under `./gradlew test`.
- **Docs workflow** — builds and deploys in separate jobs, so re-running a failed deploy reuses the uploaded site.
- **CodeQL** — off until it supports Kotlin 2.5; `AGENTS.md` has the command that turns it back on.

### Dependencies

Kotlin 2.4.21 → 2.5.0 · Kotlin scripting runtime 2.4.10 → 2.5.0 · common-utils 5.4.0 → 5.5.0 · prometheus-proxy 4.7.0 → 4.8.0 · prometheus-proxy-ktor 4.8.0, new · Jython 2.7.4 → 2.7.5 · Playwright 1.65.1 → 1.65.2

[Full changelog: 3.6.2…3.7.0](https://github.com/readingbat/readingbat-core/compare/3.6.2...3.7.0)

## v3.6.2 — 2026-11-30

Dependency release. ReadingBat no longer pulls in the Resend email client, which takes `org.json:json` and its medium-severity advisory (CVE-2026-59171) off the classpath, for the server and for anything that depends on `readingbat-core`. Drop-in bump from 3.6.1.

### Removed

- **Resend** — ReadingBat sends no email through Resend, but common-utils' `email-utils` brought in `resend-java` for a service ReadingBat never used, and with it OkHttp 5 and `org.json:json`. The dependency now excludes it, and the exclude is published, so consumers lose those jars too. OkHttp 4 stays, because common-utils sends Zipkin traces with it.
- **Resend settings** — `RESEND_API_KEY` and `RESEND_SENDER_EMAIL`, and their `readingbat.site.*` properties, which nothing read. A deployment that still sets them can drop them.

### CI and tooling

- **Dependabot alerts cover the Gradle dependencies** — a new workflow submits the resolved runtime classpath to GitHub's dependency graph on each push to master, which before listed no Gradle manifests.
- **Publishing credentials come from the macOS keychain** — `make publish-snapshot` and `make publish-maven-central` read Maven Central's user token from the keychain, as they already read the GPG passphrase, so it no longer has to sit in `~/.gradle/gradle.properties`.
- **`make release` cuts a release** — gated by `make release-check`, which publishes nothing and checks for a clean, up-to-date `master`, dated release notes with a full-changelog link, passing CI for HEAD, and a version Maven Central doesn't have yet. It then builds and tests, asks, publishes to Maven Central, and pushes the tag.

### Dependencies

Gradle 9.8.2 → 9.9.3 · Ktor 3.6.1 → 3.6.2 · common-utils 5.2.0 → 5.4.0 · Dokka 2.2.0 → 2.3.0 · Exposed 1.6.0 → 1.6.1 · Flyway 13.12.0 → 13.13.0 · prometheus-proxy 4.4.1 → 4.7.0 · logback 1.6.8, now declared directly since prometheus-proxy 4.7.0 no longer brings it in · kotlinx-serialization 1.12.0 → 1.13.0 · PostgreSQL driver 42.7.14 → 42.7.15 · Cloud SQL socket factory 1.30.2 → 1.31.1 · Kotest 6.2.6 → 6.2.7 · Playwright 1.64.0 → 1.65.1 · detekt alpha.6 → alpha.7 · Resend 4.30.0 → removed · setup-java action 6.1.0 → 6.3.0 · setup-gradle action 6.4.0 → 6.4.1 · zizmor action 0.8.0 → 0.8.1 · zensical 0.0.74 → 0.1.4 · pymdown-extensions 12.3 → 13.1.2

[Full changelog: 3.6.1…3.6.2](https://github.com/readingbat/readingbat-core/compare/3.6.1...3.6.2)

## v3.6.1 — 2026-11-03

Admin-page release. The Sessions page shows when each session logged in and where it was, and no longer splits one session across several rows. Drop-in bump from 3.6.0.

### Changed

- **Login time** — the "Last Activity" column is now "Date", the login time as `MM/dd/yy HH:mm` in the server's time zone (named in the header), and rows are sorted newest login first.
- **Location** — City, State, and Country are one comma-separated column, leaving out blank and `Unknown` parts.
- **One row per session** — the Remote Host, ISP, and User Agent columns are gone, and the query no longer groups by them, so a session whose IP or user agent changed is one row with its full request count. A session still shows as two rows if its IP moves to a different city.
- **A week by default** — the Sessions page covers the last 7 days, up from 2.

### Dependencies

Resend 4.29.0 → 4.30.0

[Full changelog: 3.6.0…3.6.1](https://github.com/readingbat/readingbat-core/compare/3.6.0...3.6.1)

## v3.6.0 — 2026-11-02

Security release. The server connects to PostgreSQL with the PostgreSQL JDBC driver (`org.postgresql:postgresql`) instead of pgjdbc-ng, whose final release (0.8.9, May 2021) bundles Netty 4.1.63 — one critical and seven high CVEs, never to be fixed there — and the database's TLS connection ran through it.

### Upgrade

`DBMS_URL` changes form; keep the host, port, and database:

```
jdbc:pgsql://<host>:<port>/readingbat?ssl.mode=Require        # before
jdbc:postgresql://<host>:<port>/readingbat?sslmode=require    # after
```

Leave `DBMS_DRIVER_CLASSNAME` unset (the default is now `org.postgresql.Driver`), or remove it if it names `com.impossibl.postgres.jdbc.PGDriver`. A server still on the old settings stops at startup with a message naming the replacement. See [Configuration](configuration/index.md).

### Changed

- **PostgreSQL JDBC driver** — already on the runtime classpath for Cloud SQL and already what the database tests ran against. Exposed now picks `PostgreSQLDialect` in place of `PostgreSQLNGDialect`, which differ only in auto-commit around `SchemaUtils` create and drop calls the server does not make.
- **Old settings fail fast** — the pgjdbc-ng driver class, a `jdbc:pgsql:` URL, and a migrated URL that still says `ssl.mode` (which the new driver would ignore) are rejected before the connection pool is built. The messages never echo the URL, which can carry a password.

### Security

- **No more Netty 4.1.63 in the database path** — pgjdbc-ng relocated it under `com.impossibl.shadow.io.netty`, out of reach of the 4.2.x the server uses for HTTP, and Docker Scout reports CVE-2026-75595 (critical) and seven high CVEs against it. Its `pom.properties` also hid the real 4.2.x from scanners in consumers' fat jars.

### Dependencies

Removed `com.impossibl.pgjdbc-ng:pgjdbc-ng-all` 0.8.9

[Full changelog: 3.5.1…3.6.0](https://github.com/readingbat/readingbat-core/compare/3.5.1...3.6.0)

## v3.5.1 — 2026-11-02

Memory-fix release. 3.5.0 moved Kotlin script evaluation to Kotlin 2.4.21, and from 2.4.20 its JSR-223 engine keeps every script state reachable — about 27 MB apiece — while the script pools start a new state for every evaluation. Heap grew with every Kotlin challenge a server evaluated, enough to exhaust a 2 GB heap over `readingbat-java-content`'s Kotlin challenges. 3.5.1 pins the scripting runtime back to 2.4.10. No configuration or upgrade steps — a drop-in bump from 3.5.0.

### Fixed

- **Kotlin script evaluation no longer exhausts the heap** — `kotlin-scripting-jsr223` declares `strictly 2.4.10`, and the whole scripting stack resolves to 2.4.10 with it, while the project still builds with Kotlin 2.4.21. The strict version is published, so it also overrides the 2.4.21 that common-utils asks for, and consumers get the pin without declaring one of their own. On a 2 GB heap, `readingbat-java-content`'s Kotlin sweep stays between 300 and 580 MB after GC, where 3.5.0 climbs to 2,043 MB and fails with `OutOfMemoryError`.
- **Request logging records logged-in users only** — every visitor to the public pages carries a browser-session cookie, and every request that carried one used to be written to `server_requests` and `browser_sessions`, so crawlers and bots that keep cookies filled both tables. A request without a login now writes neither and skips the duration update, and a new anonymous visitor no longer costs an ipgeolocation.io lookup. Active-session counts, on the admin pages and in the Prometheus metrics, now count logged-in sessions only. Rows already in the tables are left alone.

### Testing

- **Testcontainers 2.x** — PostgreSQL support is now published as `org.testcontainers:testcontainers-postgresql`; the old `org.testcontainers:postgresql` stops at 1.21.4, and neither Dependabot nor `make versions` offers a move to a renamed module. Anything that depends on the old module alongside `readingbat-kotest` should move too, since both carry `org.testcontainers.containers.PostgreSQLContainer`.
- **Nothing to set up but a running Docker daemon** — the test task no longer pins the Docker API version, which only restated Testcontainers' own default, and no longer disables Ryuk, so the PostgreSQL container is removed even if the test JVM dies. The test database now runs PostgreSQL 17; see [Testing](testing/index.md).
- **CI no longer starts a database nothing uses** — the test workflow's PostgreSQL service container and `DBMS_*` variables fed only the production connection pool, which no test creates.

### CI and tooling

- **`make ci` runs the GitHub checks locally** — CSS freshness, the build and tests, zizmor, and the docs build that CI otherwise runs only after a merge to master. `make -k ci` keeps going past a failure.

### Dependencies

Kotlin scripting runtime 2.4.21 → 2.4.10 · Gradle 9.8.1 → 9.8.2 · common-utils 5.1.1 → 5.2.0 · Ktor 3.6.0 → 3.6.1 · Exposed 1.5.1 → 1.6.0 · Flyway 13.10.0 → 13.12.0 · Prometheus Java client 1.9.0 → 1.10.0 · prometheus-proxy 4.3.0 → 4.4.1 · kotlinx-serialization 1.11.0 → 1.12.0 · Resend 4.28.0 → 4.29.0 · Cloud SQL socket factory 1.30.1 → 1.30.2 · Kotest 6.2.5 → 6.2.6 · Playwright 1.63.0 → 1.64.0 · Testcontainers 1.21.4 → 2.0.5 · versions plugin 0.66.0 → 0.67.0 · setup-java action 6.0.1 → 6.1.0 · setup-python action 7.0.0 → 7.1.0 · zizmor action 0.6.4 → 0.8.0 · zensical 0.0.70 → 0.0.74

[Full changelog: 3.5.0…3.5.1](https://github.com/readingbat/readingbat-core/compare/3.5.0...3.5.1)

## v3.5.0 — 2026-10-12

Monitoring and maintenance release. Until now the only memory signal the server produced was the OOM itself, and afterwards there was nothing left to explain it. It now exports JVM metrics and says at startup whether an OOM will leave a heap dump behind. The CI workflows are hardened too: audited by zizmor, pinned to commit SHAs that Dependabot keeps current, and scanned by CodeQL's default setup. No configuration required, though enabling heap dumps in production is recommended. The public `Metrics` properties are now Prometheus 1.x types, which is source-breaking for anything that records to them from outside the library (`labels(...)` → `labelValues(...)`).

### Monitoring

- **JVM metrics are exported** — heap, GC, thread, and class-loading collectors are scrapeable (on `:8083/metrics` by default) alongside the application metrics. Heap that fails to fall back after a GC is the symptom to alert on: `jvm_memory_used_bytes{area="heap"}`.
- **Startup reports whether an OOM will be diagnosable** — the server logs whether the JVM will write a heap dump on `OutOfMemoryError`, and warns when it will not. Enable with `JAVA_TOOL_OPTIONS="-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<dir>"`, on a volume that outlives the process; see [Configuration](configuration/index.md). Local runs (`./gradlew run`, `make uber`) now dump to `build/`.
- **Metrics use the Prometheus Java client 1.x** — required by common-utils 5 and prometheus-proxy 4.2. The metrics endpoint now serves the 1.x `PrometheusRegistry`, so a collector registered in the old 0.x `CollectorRegistry` compiles, runs, and is never scraped. `JvmMetricsTest` checks the JVM collectors against the registry that is actually served. JVM metrics carry their 1.x names (`jvm_memory_used_bytes`, `jvm_classes_currently_loaded`), not the 0.x names most published dashboards still use.

### Changed

- **File-system content paths are relative to the source root** — since common-utils 4.x, `FileSystemSource.file(path)` resolves against `pathPrefix` itself, so prepending it as well doubled the prefix on the upgrade: invisible for a `"./"` root, fatal for `"../"`.
- **The apparent Kotlin eval leak was the test harness** — under `./gradlew test`, heap climbed about 1 MB per Kotlin script eval because Kover's coverage agent holds every classloader it sees. Production and `./gradlew run` do not leak (#128).
- **The docs site builds with zensical alone** — `zensical.toml` named the emoji extension by its Material for MkDocs path, which zensical remaps only in YAML configs, so a local `uv run zensical build` failed with `No module named 'material'`. CI had masked it by also installing `mkdocs-material`; the config now names `zensical.extensions.emoji`, and the workflow installs zensical alone.

### CI and tooling

- **The CI workflows are audited and pinned** — zizmor now audits every workflow, locally with `make zizmor` and in CI, where its findings land in code scanning. The 27 issues it found are fixed: every action is pinned to a full commit SHA, checkouts no longer leave the job token in `.git/config`, and each workflow declares its own permissions. Dependabot bumps the pins weekly, as one grouped PR after a 7-day cooldown. CodeQL moves to code scanning's default setup, replacing a workflow that GitHub had disabled since 2023 and that pinned a `codeql-action` release with an unpatched advisory.
- **`make versions` shows only what is behind** — the dependencies with newer versions and any it could not check, where it used to list every up-to-date dependency first; `make versions-all` still prints that full report. Both run the root project's check alone, which already covers every module, so the report no longer prints three times.

### Dependencies

Gradle 9.7.1 → 9.8.1 · Kotlin 2.4.10 → 2.4.21 · common-utils 3.2.2 → 5.1.1 · prometheus-proxy 4.0.1 → 4.3.0 · Prometheus Java client 0.16.0 → 1.9.0 · Exposed 1.5.0 → 1.5.1 · Flyway 13.7.0 → 13.10.0 · PostgreSQL driver 42.7.13 → 42.7.14 · Resend 4.26.0 → 4.28.0 · Cloud SQL socket factory 1.30.0 → 1.30.1 · Kover 0.9.9 → 0.9.11 · kotlinter 5.6.0 → 5.7.0 · buildconfig 6.1.1 → 6.1.2 · versions plugin 0.64.0 → 0.66.0 · zensical 0.0.63 → 0.0.70

[Full changelog: 3.4.0…3.5.0](https://github.com/readingbat/readingbat-core/compare/3.4.0...3.5.0)

## v3.4.0 — 2026-09-21

Rendering-correctness and maintenance release, with one breaking API change. The language tabs did not read as tabs in Safari, the rule beneath them stopped short of both screen edges, and the app depended on a CDN for images it already carried in its own jar. No configuration or upgrade steps for the app itself; `Endpoints.STATIC_ROOT` has been removed, which is source-breaking for anything compiled against the published artifact.

### Rendering

- **The selected tab is open in every browser** — the folder-tab effect works by having the selected tab paint its white background over the 1px divider below the strip, nudged down with `top: 1px`. That only lands if the tab's painted box ends exactly where the divider begins, and `nav li` was `display: inline`, so its height came from the font's ascent plus descent. Blink rounds that to whole pixels and covered the rule exactly; WebKit leaves it fractional — box bottom **159.64** against a divider at **159–160** — so 0.36px of black survived, about 0.7 device pixels at 2×. A line that looks thinner but never disappears. The tabs are now bottom-aligned inline-blocks, whose box ends at the line box bottom, which is where the divider starts, in every engine.
- **The rule beneath the tabs runs edge to edge** — it is a block inside `<body>`, whose 8px margin clipped it at both ends. It now carries a negative margin that cancels that gutter. A structural rule that stops short of the edge reads as a mistake rather than as a margin.
- **The page no longer scrolls sideways** — the tab-strip container was `min-width: 100vw`, and `100vw` counts the scrollbar: 1665px inside a 1650px viewport, 23px of stray horizontal scroll. It also undid the fix above the moment you scrolled right.
- **The tab strip is inset from the page edge** by 37px — one tab gap — so the first tab is spaced from the edge the way the tabs are spaced from each other.

### Static Assets

- **Served from the jar, not a CDN** — all 29 assets were already packaged in the jar, but `Endpoints.STATIC_ROOT` was an absolute CDN URL and `staticResources` mounts the tree at whatever that constant is, so the route has been unreachable since 1.3.0. Nothing noticed because a missing asset returns the not-found page with a **200** status. They now serve from `/static` with a one-year cache, an ETag, and a `?v=<version>` on every URL so a replaced image is never stranded behind a warm cache.
- **The CDN is now optional** — `STATIC_URL_PREFIX` (env var, or `readingbat.site.staticUrlPrefix`) sets the prefix pages emit. Point it at a CDN origin to restore the old behavior with no rebuild; the app keeps serving the files itself either way.
- **`Endpoints.STATIC_ROOT` is gone** — it conflated the mount path with the emitted URL prefix, which is what made the route unreachable. Replaced by `Endpoints.STATIC_PATH` and the new property. Deleted rather than redefined, so call sites fail loudly instead of silently changing meaning.
- **`site.webmanifest` icons fixed** — root-relative srcs against files under `icons/`: 404 from the app, already 403 on the CDN. Now relative, resolving under any prefix.
- **Images are no longer compressed** — `deflate` declared its own condition, which under Ktor's rules opted it out of the default image/video/audio exclusions, and its priority put it ahead of gzip. Every response, images included, went through it.

### Testing

- **The suite now tests in two engines** — `PlaywrightTabsTest` asserts both promises the tab strip makes (the selected tab covers the divider; the divider spans the viewport with no overflow) in Chromium *and* WebKit. The hairline was invisible to Chromium at every font size probed, so a Chromium-only test could never have caught it. These are the first WebKit tests in the project.

### Changed

- **The design record covers the tab geometry** — `DESIGN.md` now states why the tabs must be bottom-aligned inline-blocks, why the rule runs full-bleed, and where the 37px inset comes from.
- **Line endings are normalized in the index** — `.gitattributes` gained `* text=auto` and dropped the `binary` attribute from `gradlew` and `*.bat`, which had been suppressing both diffs and the `eol` conversion those same lines asked for. The generated `static/tailwind.css` and the vendored `static/prism/**` are now marked so GitHub collapses them in diffs.

### Dependencies

Gradle 9.6.1 → 9.7.1 · Ktor 3.5.2 → 3.6.0 · Exposed 1.3.1 → 1.5.0 · Flyway 13.1.0 → 13.7.0 · Kotest 6.2.3 → 6.2.5 · Playwright 1.61.0 → 1.63.0 · Cloud SQL socket factory 1.29.0 → 1.30.0 · Resend 4.13.0 → 4.26.0 · prometheus-proxy 4.0.0 → 4.0.1 · detekt alpha.5 → alpha.6 · buildconfig 6.0.10 → 6.1.1 · versions plugin 0.57.0 → 0.64.0 · zensical 0.0.52 → 0.0.63

[Full changelog: 3.3.1…3.4.0](https://github.com/readingbat/readingbat-core/compare/3.3.1...3.4.0)

## v3.3.1 — 2026-08-01

Accessibility, performance, and maintenance release. The headline fix is that answer grading — the single most important thing the app tells a student — was communicated by fill color alone and was never announced to assistive technology. No configuration or upgrade steps — a drop-in bump from 3.3.0.

### Accessibility

- **Answer grading is perceivable without color or sight** — `checkAnswers` painted each result cell green or red and did nothing else, so a screen-reader user received no result at all and a colorblind user was left comparing two fills measuring **1.36:1** against each other, far below the 3:1 WCAG 2.1 AA non-text minimum and a 1.4.1 (Use of Color) failure. Result cells now carry `✓ correct` / `✗ try again` text, and the status cell is a `role="status"` / `aria-live="polite"` region announcing `N of M correct.`
- **Controls have accessible names** — answer inputs gained `aria-label="Return value for <invocation>"`, the like/dislike buttons gained labels with their images marked decorative, and the sign-in modal's close control (a `span` with an `onClick`, unreachable by keyboard) became a real `button`.
- **Text colors pass AA** — the pass/fail colors met contrast as fills but not as text, so `rb-correct-text` (`#3E862E`) and `rb-wrong-text` (`#ED0000`) were added as separate text tokens and `rb-header` was darkened to `#337E9C`. Re-toning the tokens alone would have changed nothing: `HEADER_COLOR` was emitted as an inline style on the same elements, so the inline value won. That constant and all 13 call sites are gone.
- **Link hover no longer turns red**, which collided with the wrongness signal — it is now an underline.
- **Spinners that were never visible now work** — the like/dislike and admin spinners used `fa-spin`, but Font Awesome is not loaded on those pages. Replaced with a CSS `.rb-spinner` that honors `prefers-reduced-motion`.
- The page wordmark is now an `h1`, the language nav carries `aria-label="Languages"`, and pages emit `<meta charset>` and a viewport tag.

### Performance

- **Images got much lighter** — the four like/dislike PNGs were 1600px wide and render at 30px (**345 KB → 12 KB**), and `nervous`/`panic` moved to JPEG (**~450 KB → ~72 KB**).
- All six `img` sites gained explicit `width`/`height`, removing layout shift, plus `loading` hints.

### Changed

- **The generated stylesheet can no longer drift unnoticed** — `static/tailwind.css` is checked in, but the Gradle wiring only regenerates it on macOS, so the accessibility pass left it stale, still carrying CSS for classes nothing emits. It has been rebuilt (80,540 → 78,905 bytes), and a new `Tailwind CSS` workflow now regenerates it in CI and fails if the committed artifact does not match.
- **A design-system record** — `PRODUCT.md`, `DESIGN.md`, and `.impeccable/design.json` capture the product context and the design system the accessibility work was audited against.
- **Documentation accuracy** — `make dbreset` was referenced in four places but has never existed; all now name the real Flyway targets (`dbmigrate`, `dbclean`, `dbinfo`, `dbvalidate`). `CLAUDE.md` also shed 57 lines of content derivable from the codebase itself.
- The versions plugin is applied by its catalog id rather than a hardcoded legacy string, clearing a Gradle deprecation warning.

### Dependencies

Ktor 3.5.1 → 3.5.2 · Flyway 13.0.0 → 13.1.0 · common-utils 3.2.1 → 3.2.2 · versions plugin 0.54.0 → 0.57.0 · zensical 3.10.2 → 3.10.3 · markdown 0.0.51 → 0.0.52

[Full changelog: 3.3.0…3.3.1](https://github.com/readingbat/readingbat-core/compare/3.3.0...3.3.1)

## v3.3.0 — 2026-07-26

Modernization + maintenance release. Adopts Kotlin's experimental collection-literal syntax across the codebase, refreshes dependencies (with major bumps to Flyway 13, prometheus-proxy 4.0, and common-utils 3.x), and lands a handful of code-quality cleanups. No configuration or upgrade steps — a drop-in bump from 3.2.1.

### Changed

- **Kotlin collection literals** — enabled the experimental `-Xcollection-literals` compiler flag and converted 191 call sites across `src` and `test`: `emptyList()` → `[]`, `listOf(...)` → `[...]`, and `mutableListOf(...)` → `[...]`, the last with an explicit `MutableList<T>` type on the declaration so mutability is never inferred away. The flag scopes to project sources only — the JSR-223 engine that evaluates content DSL files at runtime is unaffected, so DSL content keeps using `listOf()`/`mutableListOf()`.
- **Build-script structure** — the Dokka configuration moved into a root-level `configureDokka()` helper, and `configureVersions()` moved into an `allprojects {}` block.
- **Code-quality cleanups** — removed redundant imports of symbols defined within a file's own object/companion (five files), and simplified an early-return conditional in `Intercepts.isBrowsableContentPath` (`if (x) return true; return y` → `return x || y`, behavior-preserving).

### Fixed

- **Dokka is warning-free** — the unresolved `[initProperties]` KDoc link in `ContentDsl.kt` referenced a `Property` companion member that was not in scope, so it rendered as plain text. It now uses the fully-qualified custom-link-text form.

### Dependencies

Kotlin 2.4.0 → 2.4.10 · common-utils 2.9.3 → 3.2.1 · prometheus-proxy 3.2.0 → 4.0.0 · Flyway 12.10.0 → 13.0.0 · Kotest 6.2.1 → 6.2.3 · Logback 1.5.18 → 1.5.38 · PostgreSQL driver 42.7.12 → 42.7.13 · Cloud SQL socket factory 1.28.6 → 1.29.0 · Kotlinter 5.5.0 → 5.6.0 · Kover 0.9.8 → 0.9.9

[Full changelog: 3.2.1…3.3.0](https://github.com/readingbat/readingbat-core/compare/3.2.1...3.3.0)

## v3.2.1 — 2026-07-03

Maintenance release: a Gradle 9.6.1 upgrade, a routine dependency refresh, and two small build/test polish items. No functional changes to the running server and no upgrade steps — a drop-in bump from 3.2.0.

### Changed

- **Gradle 9.6.1** — the wrapper moves from 9.5.1 to 9.6.1.
- **Smarter pre-release version filter** — `configureVersions()` rejects a pre-release candidate only when the *current* dependency is stable, so libraries tracked on a pre-release line (e.g. the detekt 2.0 alpha) keep surfacing newer pre-releases. The `dependencyUpdates` task is also marked incompatible with the configuration cache.
- **`TestSupport.forEachAnswer` takes a `suspend` block** — matching the suspend `functionInfo()` call site introduced in 3.2.0.

### Dependencies

Gradle 9.5.1 → 9.6.1 · common-utils 2.9.2 → 2.9.3 · Ktor 3.5.0 → 3.5.1 · Exposed 1.3.0 → 1.3.1 · Kotest 6.2.0 → 6.2.1 · Flyway 12.8.1 → 12.10.0 · PostgreSQL driver 42.7.11 → 42.7.12 · Cloud SQL socket factory 1.28.4 → 1.28.6 · Playwright 1.60.0 → 1.61.0 · detekt 2.0.0-alpha.4 → 2.0.0-alpha.5 · maven-publish 0.36.0 → 0.37.0

[Full changelog: 3.2.0…3.2.1](https://github.com/readingbat/readingbat-core/compare/3.2.0...3.2.1)

## v3.2.0 — 2026-06-15

Security-hardening release. A multi-agent security review surfaced 48 confirmed findings (7 high, 19 medium, 22 low); all 48 are addressed here, alongside a batch of WebSocket/caching reliability fixes and the 3.1.9-era build/tooling cleanup.

!!! warning "Upgrade note — `SESSION_SECRET` is now required in production"

    Session cookies are now signed and encrypted, so the server **will not start
    in production without a `SESSION_SECRET`**. Generate one with
    `openssl rand -hex 32`, set it via the `SESSION_SECRET` environment variable,
    use the **same value on every node**, and note that **rotating it invalidates
    all existing sessions**. See [Configuration › Secrets](configuration/index.md#secrets).

### Security

- **Signed + encrypted session cookies** (`SessionTransportTransformerEncrypt`, AES-128 + HMAC-SHA256). The cookies were previously unsigned plaintext, allowing the `userId` to be forged for a trivial authentication bypass and admin takeover.
- **Server-side code injection (RCE) removed** — answer checking no longer evaluates the user's response as a script; list/array answers are parsed and compared directly.
- **Teacher IDOR closed** — class-management actions verify class ownership.
- **XSS fixes** — student answers over WebSockets are HTML-escaped; user-controlled names in `confirm()`/`onSubmit` handlers are escaped.
- **OAuth hardening** — Google and GitHub logins require a verified email; login rotates the browser session to prevent fixation.
- **Rate limiting enforced** per-IP; secrets masked in logs; the operational logging WebSocket requires admin.

### Reliability

- **WebSockets** — fixed pinger concurrent-modification crashes, removed a shared dispatcher that blocked all clients, collapsed N+1 blocking JDBC, and made the answer dashboard drop-oldest under backpressure.
- **Caching** — geo cache short-circuits the DB, drops its global mutex, stops caching failures permanently, and is size-bounded; a dir-contents cache key mismatch is fixed; per-user answer channels are bounded.
- **Parsing & startup** — nested-brace Kotlin script conversion, Java invocation ordering, quote-aware Python list parsing, a non-numeric env-var startup crash, and a bounded answer-check loop.
- **`Challenge.functionInfo()` is now `suspend`** — the blocking script eval runs on `Dispatchers.IO` instead of bridging through `runBlocking` inside request/WS coroutines.

### Dependencies

common-utils → 2.9.2 · Kotlin 2.4.0 · Ktor 3.5.0 · Exposed 1.3.0 · Kotest 6.2.0 · detekt 2.0.0-alpha.4 · HikariCP 7.1.0 · prometheus-proxy 3.2.0

[Full changelog: 3.1.8…3.2.0](https://github.com/readingbat/readingbat-core/compare/3.1.8...3.2.0)
