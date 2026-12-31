# Release Notes

## v3.10.0 — 2026-12-31

A security release. A crafted link to a class summary could run script in the account of the teacher who opened it. **Upgrade if teachers use your site:** every version from 1.3.0 to 3.9.0 is affected. A push that breaks a challenge also no longer takes it off the site, and clearing answers now deletes them.

**There is no new migration since 3.9.0.** If you are upgrading from an earlier version, follow the upgrade steps in the [3.9.0 notes](https://github.com/readingbat/readingbat-core/releases/tag/3.9.0) first.

Before you upgrade, also check these:

- **Group or challenge descriptions that contain HTML with Tailwind classes** may look different. The stylesheet now has only the classes that ReadingBat's own pages use.
- **Code that calls `User.resetHistory` moves to `User.clearAnswers`,** which takes the challenges to clear. `User.correctAnswersKey` and `User.challengeAnswersKey` are gone.
- **The first start on the new version evaluates every challenge again,** in the background, which takes memory, as the 3.9.0 notes describe. Stored content is served meanwhile.

### Highlights

- **The class summary no longer runs script from a link.** The page put the link's group name into its own script unescaped. It now uses only the names of groups that exist, and escapes them. Sending such a link took the class code, which every enrolled student has.
- **Three libraries move past known vulnerabilities,** one high, in github-api, and five medium. ReadingBat gives github-api only the names in your content DSL, so the high one needs a DSL file you don't trust.
- **A push that breaks a challenge no longer takes it off the site.** The rest of the push goes live, and the broken challenge keeps its old source and answers until a push fixes it, through restarts too. The admin page names the challenges kept in an old version, and the new `challenge_evaluation_failed_count` metric counts the failures. This needs stored content. A challenge with no old version has a page that says it is unavailable.
- **One challenge that can't be evaluated no longer breaks other pages,** such as the student and class summaries. A script that never ends is run once, not on every visit, and any other failure is tried again an hour later.
- **"Clear answer history" deletes the answers.** It used to keep a blank answer for each question, so a teacher's group page counted the student as having started. "# that started" now counts only students who have given an answer.
- **Deleting a class asks first even if its description has an apostrophe.** The apostrophe broke the prompt, so the browser deleted the class at once.
- **Checking answers no longer hangs on "Checking answers..."** when the login has expired or the server doesn't reply. The page asks the student to reload it and try again, and does the same for a like or dislike.
- **Quotes or an `&` in a group or challenge name no longer break the challenge's page.**
- **A teacher's pages no longer miss their last live update** on a busy server.
- **The stylesheet is 18 KB instead of 79 KB,** or 4.5 KB instead of 17 KB compressed.
- **`make advisories` checks the shipped libraries for security advisories.** `make release` runs it, and a workflow runs it every week.

### Dependencies

common-utils 6.1.0 → 6.2.0 · github-api 1.330 → 1.332 · Jackson 2.23.0 → 2.23.1 · okhttp 4.12.0 → 5.4.0 · ClassGraph 4.8.200 → 4.8.201 (`readingbat-kotest`)

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.9.0...3.10.0

---

## v3.9.0 — 2026-12-23

A content release. The server keeps its evaluated content in the DBMS, so a restart serves it at once instead of downloading and compiling it again, and a push to a content repo reaches the site without a restart. The `make` commands for the database, broken since June 2025, work again.

**Upgrade step: run `make dbmigrate` before deploying,** as the role the server signs in with, so that it owns the new `content_snapshots` table. Without the table the server still starts, but builds its content each time. If the earlier migrations were applied without Flyway, so that the database has no Flyway history, run `./gradlew flywayBaseline -Pflyway.baselineVersion=005` first.

Before you upgrade, also check these:

- **A push to an included content repo now runs on the server within minutes,** not at the next restart, when `contentCachingEnabled` and `dbmsEnabled` are on. Set `CONTENT_CHECK_INTERVAL_MINS=0` to check only at startup. Set `GITHUB_OAUTH` too, since GitHub allows only 60 calls an hour without a token.
- **The first start on each new readingbat-core version evaluates every challenge,** which takes memory. Without stored content, which is the default, every start of a production server does. On readingbat.com, with 430 challenges, 1 CPU, and 2 GB, it peaked at 1.77 GB with the heap limited to 60% of memory (`-XX:MaxRAMPercentage=60`). At 75%, an earlier test reached the 2 GB limit, where a container can be killed.
- **Code that calls `sysAdminRoutes` drops the second argument,** and the public `ContentCaches` object is gone.

### Highlights

- **A restart serves content at once.** The groups, challenges, source, and answers are kept in PostgreSQL, and a server with `contentCachingEnabled` on starts from them, without a script engine or GitHub. With readingbat-site's 430 challenges, on 1 CPU and 2 GB, a restart served its content after 2 seconds in a test. Two starts on readingbat.com with nothing stored served content after 30 and 52 seconds, and had evaluated every challenge after 145 and 257 seconds. Once content is stored, the first start on a new version serves it at once too, and evaluates in the background.
- **Challenges are evaluated in the background.** A production server evaluates every challenge after it loads its content, not the first time someone opens one. Until that finishes, a page that needs a challenge it hasn't reached yet still waits for it.
- **Changed content is picked up without a restart.** At startup and every 10 minutes, the server checks whether anything its content uses has changed. If so, it builds the new content in the background, evaluating only the challenges that changed, and serves the old content until the new is complete. If a `Content.kt` or a repo fails to load, the site keeps what it had, and the new `content_build_failed_count` metric counts the failure. A single challenge that can't be evaluated is only logged: the new content goes live, and the pages that need that challenge's answers show an error.
- **GitHub repos are read as one archive each,** instead of about seven API calls for each challenge group, and public repos can be read without credentials.
- **The server waits at most two minutes for a challenge's script,** so an endless loop can't hold up later updates. It can't stop the loop itself, which goes on using a CPU until the server exits, and each visit to that challenge starts another. After fixing such a challenge, restart the server.
- **The admin pages show when the content was built,** from which commits, and how many of its challenges have been evaluated. "Reset ReadingBat Content" builds it once instead of twice.
- **Language and group pages are faster for signed-in users.** They ran one query for each challenge to draw the check marks, over 200 for readingbat-site's Python page, and now run one for the whole page.
- **"Check for New Content" on the system admin page** checks for changes at once, so a push doesn't have to wait for the next check. "Reset Challenges Cache", "Load All Challenges", "Delete all content in content cache", and `/admin`'s "Delete All Data" are gone, since stored content leaves them without a use.
- **`make dbmigrate`, `dbinfo`, `dbvalidate`, and `dbclean` work again,** on the database that `DBMS_URL`, `DBMS_USERNAME`, and `DBMS_PASSWORD` name. `make dbclean`, which drops everything, refuses any address but `localhost:5432`, and refuses to run while a `FLYWAY_*` variable or `flyway.*` property is set.
- **`make db-start` stands up a local database for development.** It runs PostgreSQL 18 in a Docker container and creates and migrates the `readingbat` database. `make db-stop` stops it, and `make db-reset` starts it over.
- **CI.** The Tailwind CSS check runs on Linux, since GitHub often had no macOS runner free for it.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.8.0...3.9.0

---

## v3.8.0 — 2026-12-20

A security and release-process release. prometheus-proxy moves to 4.11.0, a security release whose Netty 4.2.22.Final fixes two high-rated advisories, one a denial of service in the HTTP/2 code the embedded agent's gRPC connection runs on, and common-utils moves to 6.1.0 with it. The agent's stop is bounded at 5 seconds, and `forEachChallenge` failures now carry their exceptions.

**Upgrade note.** common-utils 6.x is not binary compatible with 5.x. A project that depends on common-utils itself, as well as on readingbat-core, should move it to 6.1.0: Gradle resolves one version for both, so code compiled against 5.x can fail with `NoSuchMethodError`.

### Highlights

- **prometheus-proxy 4.11.0, a security release.** Its Netty 4.2.22.Final fixes CVE-2026-147423 (high), a denial of service in the HTTP/2 code every gRPC connection runs on, the embedded agent's included, along with CVE-2026-147407 (high) and CVE-2026-147405. common-utils moves to 6.1.0, the version 4.11.0 is built against.
- **The Prometheus agent's stop waits at most 5 seconds,** not the Ktor plugin's 30, unless `prometheus-proxy.agent.stop-timeout` sets a time. The plugin stops the agent before the server drains its requests, and Cloud Run kills a container 10 seconds after SIGTERM, so a stop that hung for 30 seconds would cut the drain short.
- **`forEachChallenge` failures carry their exceptions.** The error it throws keeps Kotest's `forAll` summary, with the first failed challenge's exception as its cause and the rest as suppressed exceptions, so a content repo's CI shows where a challenge failed. `forEachFuncInfo` does the same, and both signatures are unchanged.
- **Releases and CI.** A release takes only pull requests whose commits the maintainer signed (`make release-prs`), and its tag is signed too. Pull requests go to a new `develop` branch, and `make release` fast-forwards `master` to the release, which deploys the docs site. Coverage uploads sign in to Codecov with OIDC instead of a stored token, the docs build from `website/uv.lock`, test stderr shows in the console, and the unused `.codeclimate.yml` is gone.

### Dependencies

prometheus-proxy and prometheus-proxy-ktor 4.8.0 → 4.11.0 · common-utils 5.5.0 → 6.1.0 · Ktor 3.6.2 → 3.6.3 · Exposed 1.6.1 → 1.6.2 · Flyway 13.13.0 → 13.15.0 · logback-classic 1.6.8 → 1.6.10 · Cloud SQL socket factory 1.31.1 → 1.31.3 · Gradle 9.9.3 → 9.9.4 · Dokka 2.3.0 → 2.3.1 · Kotest 6.2.7 → 6.3.0 · Playwright 1.65.2 → 1.66.1 · detekt 2.0.0-alpha.7 → 2.0.0-alpha.8 · kotlinter 5.7.0 → 6.0.0

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.7.0...3.8.0

---

## v3.7.0 — 2026-12-02

A monitoring and toolchain release. The Prometheus agent now runs inside the server through prometheus-proxy's Ktor plugin, and Kotlin, along with the scripting runtime that evaluates the Kotlin challenges, moves to 2.5.0. Answer inputs also get an edge with enough contrast to see.

**Upgrade step required.** The server no longer reads the `agent` section of `application.conf` or `AGENT_ENABLED`, and **it stops at startup while `agent.enabled` or `AGENT_ENABLED` is `true`**, with a message naming the replacement. Move the settings to the `prometheus-proxy.agent` section:

- `agent.proxy.hostname` → `prometheus-proxy.agent.proxy`, or the `PROMETHEUS_PROXY` environment variable
- `agent.consolidated` → `prometheus-proxy.agent.consolidated`
- each `agent.pathConfigs` entry → a `prometheus-proxy.agent.paths` entry (`path`, `url`)

Then remove `agent.enabled` and `AGENT_ENABLED`. `PROMETHEUS_AGENT_TOKEN` and `PROMETHEUS_PROXY_CERT` give the token and the proxy's certificate. The agent stays off without a proxy. The server's metrics are served at `readingbat_metrics` unless `prometheus-proxy.agent.path` names another; set it to `agent_metrics` to keep a Prometheus job that scrapes the old path. A consumer that pinned the Kotlin scripting runtime to 2.4.10 itself should drop that pin, or it stays on 2.4.10.

### Highlights

- **The Prometheus agent runs inside the server.** readingbat-core embeds it with prometheus-proxy's Ktor plugin in place of `startAsyncAgent`. The plugin starts the agent once the server has started, stops it as the server stops, and serves the server's metrics registry in-process, so the agent no longer scrapes the server's own `:8083/metrics`. The agent's own metrics go to `prometheus-proxy.agent.metrics-proxy-path` when it is set. The System Configuration page shows whether the agent is off, connecting, or connected, and to which proxy.
- **Kotlin 2.5.0, and the scripting runtime follows it.** The JSR-223 engine in Kotlin 2.4.20 and 2.4.21 kept every script state reachable, about 27 MB each, so readingbat-core held the runtime at 2.4.10. 2.5.0 frees the state again. On a 2 GB heap, `readingbat-java-content`'s `ContentTests` levels off near 600 MB after GC on 2.5.0, as on 2.4.10, while 2.4.21 runs out of memory partway through the Kotlin sweep. 2.5.0's engine is slower, though: that sweep takes about 17 s against 11 s.
- **Answer inputs have a visible edge.** A `border-gray-400` utility drew it at 2.6:1 against white, under the 3:1 that WCAG asks of a control's boundary. It now uses the Field Border token, `#767676`, at 4.5:1, and a browser test guards it.
- **The `agent_id` label on every metric is the server process's id,** not the agent's launch id, since the plugin starts the agent after the metrics are set up. It is still unique per process, so replicas behind a consolidated path stay apart.
- **CI and tooling.** Kover no longer instruments the Kotlin compiler, whose 2.5.0 token table broke under the coverage agent's added field. The docs workflow builds and deploys in separate jobs, so re-running a failed deploy works. CodeQL code scanning is off until it supports Kotlin 2.5.

### Dependencies

Kotlin 2.4.21 → 2.5.0 · Kotlin scripting runtime 2.4.10 → 2.5.0 · common-utils 5.4.0 → 5.5.0 · prometheus-proxy 4.7.0 → 4.8.0 · prometheus-proxy-ktor 4.8.0, new · Jython 2.7.4 → 2.7.5 · Playwright 1.65.1 → 1.65.2

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.6.2...3.7.0

---

## v3.6.2 — 2026-11-30

A dependency release: ReadingBat no longer pulls in the Resend email client, which takes `org.json:json` and its medium-severity advisory (CVE-2026-59171) off the classpath, for the server and for anything that depends on `readingbat-core`. No configuration or upgrade steps are required; this is a drop-in bump from 3.6.1.

### Highlights

- **No more Resend.** ReadingBat sends no email through Resend, but common-utils' `email-utils` brought in `resend-java` for a service ReadingBat never used, and with it OkHttp 5 and `org.json:json`. The dependency now excludes it, and the exclude is published, so consumers lose those jars too. OkHttp 4 stays, because common-utils sends Zipkin traces with it. The `RESEND_API_KEY` and `RESEND_SENDER_EMAIL` settings, which nothing read, are gone; a deployment that still sets them can drop them.
- **Dependabot alerts cover the Gradle dependencies.** A new workflow submits the resolved runtime classpath to GitHub's dependency graph on each push to master. Before, the graph listed no Gradle manifests, so an empty alert list said nothing about the Kotlin and Java dependencies.
- **Publishing credentials come from the macOS keychain.** `make publish-snapshot` and `make publish-maven-central` read Maven Central's user token from the keychain, as they already read the GPG passphrase, so the token no longer has to sit in `~/.gradle/gradle.properties`, which every Gradle build on the machine is given.
- **`make release` cuts a release.** After `make release-check` confirms the checkout is fit to publish, it builds and tests, asks, publishes to Maven Central, and pushes the tag. `make release-check` publishes nothing: it checks for a clean, up-to-date `master`, dated release notes with a full-changelog link, passing CI for HEAD, and a version Maven Central doesn't have yet.

### Dependencies

Gradle 9.8.2 → 9.9.3 · Ktor 3.6.1 → 3.6.2 · common-utils 5.2.0 → 5.4.0 · Dokka 2.2.0 → 2.3.0 · Exposed 1.6.0 → 1.6.1 · Flyway 13.12.0 → 13.13.0 · prometheus-proxy 4.4.1 → 4.7.0 · logback 1.6.8, now declared directly since prometheus-proxy 4.7.0 no longer brings it in · kotlinx-serialization 1.12.0 → 1.13.0 · PostgreSQL driver 42.7.14 → 42.7.15 · Cloud SQL socket factory 1.30.2 → 1.31.1 · Kotest 6.2.6 → 6.2.7 · Playwright 1.64.0 → 1.65.1 · detekt alpha.6 → alpha.7 · Resend 4.30.0 → removed · setup-java action 6.1.0 → 6.3.0 · setup-gradle action 6.4.0 → 6.4.1 · zizmor action 0.8.0 → 0.8.1 · zensical 0.0.74 → 0.1.4 · pymdown-extensions 12.3 → 13.1.2

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.6.1...3.6.2

---

## v3.6.1 — 2026-11-03

An admin-page release: the Sessions page shows when each session logged in and where it was, and no longer splits one session across several rows. No configuration or upgrade steps are required; this is a drop-in bump from 3.6.0.

### Highlights

- **Login time instead of last activity.** The "Last Activity" column, the time since a session's latest request, is now "Date": the login time as `MM/dd/yy HH:mm` in the server's time zone, which the header names (for example `Date (UTC)`). Rows are sorted newest login first.
- **One Location column.** City, State, and Country are joined with commas, leaving out blank and `Unknown` parts.
- **One row per session.** The Remote Host, ISP, and User Agent columns are gone, and the query no longer groups by them, so a session whose IP or user agent changed partway through is one row with its full request count instead of several with the count divided among them. A session still shows as two rows if its IP moves to a different city.
- **A week of sessions by default.** The Sessions page covers the last 7 days unless the link asks for another span, up from 2.

### Dependencies

Resend 4.29.0 → 4.30.0

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.6.0...3.6.1

---

## v3.6.0 — 2026-11-02

A security release that replaces the database driver. The server now connects to PostgreSQL with the PostgreSQL JDBC driver (`org.postgresql:postgresql`) instead of pgjdbc-ng, whose final release (0.8.9, May 2021) bundles its own copy of Netty 4.1.63 — one critical and seven high CVEs, none of which pgjdbc-ng will ever pick up a fix for — and the server's TLS connection to the database ran through it.

**Upgrade step required.** Change `DBMS_URL` from pgjdbc-ng's form to the PostgreSQL driver's, keeping the host, port, and database:

```
jdbc:pgsql://<host>:<port>/readingbat?ssl.mode=Require        # before
jdbc:postgresql://<host>:<port>/readingbat?sslmode=require    # after
```

Leave `DBMS_DRIVER_CLASSNAME` unset (it now defaults to `org.postgresql.Driver`), or remove it if it names `com.impossibl.postgres.jdbc.PGDriver`. `DBMS_USERNAME` and `DBMS_PASSWORD` are unchanged. A server still on the old settings stops at startup with a message naming the replacement. `sslmode=require` encrypts without verifying the server's certificate, as `ssl.mode=Require` did; `sslmode=verify-full` with `sslrootcert` adds verification.

### Highlights

- **The database connection no longer runs through Netty 4.1.63.** pgjdbc-ng relocated that Netty under `com.impossibl.shadow.io.netty`, so it never resolved against the 4.2.x the server uses for HTTP. Docker Scout reports CVE-2026-75595 (critical) and seven high CVEs against it. Its `pom.properties` also won the duplicate in consumers' fat jars, so scanners reported the old Netty and missed the 4.2.x the server actually runs.
- **The PostgreSQL driver was already in place.** It was on the runtime classpath for Cloud SQL, and the database tests already ran against it, so queries go through the driver the suite exercises. Exposed now picks `PostgreSQLDialect` in place of `PostgreSQLNGDialect`; the two differ only in auto-commit around `SchemaUtils` create and drop calls, which the server does not make.
- **Old settings fail fast instead of being translated.** `DbmsSettings.requireSupportedDbmsSettings` runs before the connection pool is built and rejects the pgjdbc-ng driver class, a `jdbc:pgsql:` URL, and a migrated URL that still says `ssl.mode`, which the PostgreSQL driver would ignore without a word. The messages never echo the URL, which can carry a password. Translating old URLs was rejected because any other pgjdbc-ng-only parameter would be dropped silently.

### Dependencies

Removed `com.impossibl.pgjdbc-ng:pgjdbc-ng-all` 0.8.9 (and with it the bundled Netty 4.1.63)

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.5.1...3.6.0

---

## v3.5.1 — 2026-11-02

A memory-fix release. 3.5.0 moved Kotlin script evaluation to Kotlin 2.4.21, and from 2.4.20 its JSR-223 engine keeps every script state reachable — about 27 MB apiece — while the script pools start a new state for every evaluation. Heap grew with every Kotlin challenge a server evaluated, enough to exhaust a 2 GB heap over `readingbat-java-content`'s Kotlin challenges. 3.5.1 pins the scripting runtime back to 2.4.10. The test setup also moves to Testcontainers 2.x and drops the workarounds that had built up around it. No configuration or upgrade steps are required; this is a drop-in bump from 3.5.0.

### Highlights

- **Kotlin script evaluation no longer exhausts the heap.** `kotlin-scripting-jsr223` now declares `strictly 2.4.10`, and the whole scripting stack resolves to 2.4.10 with it, while the project itself still builds with Kotlin 2.4.21. A strict version is published, so it also overrides the 2.4.21 that common-utils asks for, and consumers get the pin without declaring one of their own. Checked against `readingbat-java-content` with its own workaround removed: on a 2 GB heap, its `ContentTests` Kotlin sweep stays between 300 and 580 MB after GC, where 3.5.0 climbs to 2,043 MB and fails with `OutOfMemoryError`.
- **Request logging records logged-in users only.** Every visitor to the public pages carries a browser-session cookie, and every request that carried one used to be written to `server_requests` and `browser_sessions`, so crawlers and bots that keep cookies filled both tables. A request without a login now writes neither and skips the duration update, and a new anonymous visitor no longer costs an ipgeolocation.io lookup. Active-session counts, on the admin pages and in the Prometheus metrics, now count logged-in sessions only. Rows already in the tables are left alone.
- **Testcontainers moves to 2.x.** PostgreSQL support is now published as `org.testcontainers:testcontainers-postgresql`; the old `org.testcontainers:postgresql` stops at 1.21.4, and neither Dependabot nor `make versions` offers a move to a renamed module, so the dependency had been silently stuck. Anything that depends on the old module alongside `readingbat-kotest` should move too, since both carry `org.testcontainers.containers.PostgreSQLContainer`.
- **The tests need nothing but a running Docker daemon.** The test task no longer pins the Docker API version, which only restated Testcontainers' own default, and no longer disables Ryuk, so the PostgreSQL container is removed even if the test JVM dies. `docs/TEST_CONTAINERS_DOCKER_SETUP.md` is rewritten to match and lists the old settings to remove. The test database now runs PostgreSQL 17.
- **CI no longer starts a database nothing uses.** The test workflow's PostgreSQL service container and `DBMS_*` variables fed only the production connection pool, which no test creates; the database tests start their own through Testcontainers.
- **`make ci` runs the GitHub checks locally:** CSS freshness, the build and tests, zizmor, and the docs build that CI otherwise runs only after a merge to master.

### Dependencies

Kotlin scripting runtime 2.4.21 → 2.4.10 · Gradle 9.8.1 → 9.8.2 · common-utils 5.1.1 → 5.2.0 · Ktor 3.6.0 → 3.6.1 · Exposed 1.5.1 → 1.6.0 · Flyway 13.10.0 → 13.12.0 · Prometheus Java client 1.9.0 → 1.10.0 · prometheus-proxy 4.3.0 → 4.4.1 · kotlinx-serialization 1.11.0 → 1.12.0 · Resend 4.28.0 → 4.29.0 · Cloud SQL socket factory 1.30.1 → 1.30.2 · Kotest 6.2.5 → 6.2.6 · Playwright 1.63.0 → 1.64.0 · Testcontainers 1.21.4 → 2.0.5 · versions plugin 0.66.0 → 0.67.0 · setup-java action 6.0.1 → 6.1.0 · setup-python action 7.0.0 → 7.1.0 · zizmor action 0.6.4 → 0.8.0 · zensical 0.0.70 → 0.0.74

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.5.0...3.5.1

---

## v3.5.0 — 2026-10-12

A monitoring and maintenance release. Until now the only memory signal the server produced was the OOM itself, and afterwards there was nothing left to explain it. It now exports JVM metrics and says at startup whether an OOM will leave a heap dump behind. The CI workflows are hardened too: audited by zizmor, pinned to commit SHAs that Dependabot keeps current, and scanned by CodeQL's default setup. No configuration is required, though enabling heap dumps in production is recommended. The public `Metrics` properties are now Prometheus 1.x types, which is source-breaking for anything that records to them from outside the library (`labels(...)` → `labelValues(...)`).

### Highlights

- **JVM metrics are exported.** Heap, GC, thread, and class-loading collectors are now scrapeable (on `:8083/metrics` by default) alongside the application metrics. Heap that fails to fall back after a GC is the symptom to alert on: `jvm_memory_used_bytes{area="heap"}`.
- **Startup reports whether an OOM will be diagnosable.** The server logs whether the JVM will write a heap dump on `OutOfMemoryError`, and warns when it will not. The flags belong to whoever launches the JVM, so the log line is the difference between setting an env var and knowing it took effect. Enable with `JAVA_TOOL_OPTIONS="-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<dir>"`, on a volume that outlives the process. Local runs (`./gradlew run`, `make uber`) now dump to `build/`.
- **Metrics move to the Prometheus Java client 1.x.** common-utils 5 and prometheus-proxy 4.2 require it, and the metrics endpoint now serves the 1.x `PrometheusRegistry` — so anything registered in the old 0.x `CollectorRegistry` compiles, runs, and is never scraped. The JVM collectors would have gone silently missing that way; `JvmMetricsTest` now checks them against the registry that is actually served. JVM metrics carry their 1.x names (`jvm_memory_used_bytes`, `jvm_classes_currently_loaded`), not the 0.x names most published dashboards still use.
- **The apparent Kotlin eval leak was the test harness.** Under `./gradlew test`, heap climbed about 1 MB per Kotlin script eval. A GC-root trace showed Kover's coverage agent holding every classloader it sees; production and `./gradlew run` do not leak (#128). `CLAUDE.md` now warns against measuring memory inside a test task.
- **The CI workflows are audited and pinned.** zizmor now audits every workflow, locally with `make zizmor` and in CI, where its findings land in code scanning. The 27 issues it found are fixed: every action is pinned to a full commit SHA, checkouts no longer leave the job token in `.git/config`, and each workflow declares its own permissions. Dependabot bumps the pins weekly, as one grouped PR after a 7-day cooldown. CodeQL moves to code scanning's default setup, replacing a workflow that GitHub had disabled since 2023 and that pinned a `codeql-action` release with an unpatched advisory.

### Dependencies

Gradle 9.7.1 → 9.8.1 · Kotlin 2.4.10 → 2.4.21 · common-utils 3.2.2 → 5.1.1 · prometheus-proxy 4.0.1 → 4.3.0 · Prometheus Java client 0.16.0 → 1.9.0 · Exposed 1.5.0 → 1.5.1 · Flyway 13.7.0 → 13.10.0 · PostgreSQL driver 42.7.13 → 42.7.14 · Resend 4.26.0 → 4.28.0 · Cloud SQL socket factory 1.30.0 → 1.30.1 · Kover 0.9.9 → 0.9.11 · kotlinter 5.6.0 → 5.7.0 · buildconfig 6.1.1 → 6.1.2 · versions plugin 0.64.0 → 0.66.0 · zensical 0.0.63 → 0.0.70

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.4.0...3.5.0

---

## v3.4.0 — 2026-09-21

A rendering-correctness and maintenance release, with one breaking API change. The language tabs did not read as tabs in Safari, the rule beneath them stopped short of both screen edges, and the app was depending on a CDN for images it already had in its own jar. No configuration or upgrade steps are required for the app itself; **`Endpoints.STATIC_ROOT` has been removed**, which is source-breaking for anything compiled against the published artifact.

### Highlights

- **The selected tab is now open in every browser.** The folder-tab effect works by having the selected tab paint its white background over the 1px divider below the strip, nudged down with `top: 1px`. That only lands if the tab's painted box ends exactly where the divider begins — and `nav li` was `display: inline`, so its height came from the font's ascent plus descent. Blink rounds that to whole pixels and covered the rule exactly; WebKit leaves it fractional (box bottom **159.64** against a divider at **159–160**), so 0.36px of black survived — about 0.7 device pixels at 2×, a line that looks thinner but never disappears. The tabs are now bottom-aligned inline-blocks, whose box ends at the line box bottom, which is where the divider starts, in every engine.
- **The rule beneath the tabs runs edge to edge.** It is a block inside `<body>`, whose 8px margin was clipping it at both ends; it now carries a negative margin that cancels that gutter. A structural rule that stops short of the edge reads as a mistake rather than as a margin.
- **The page no longer scrolls sideways.** The tab-strip container was `min-width: 100vw`, and `100vw` counts the scrollbar — 1665px inside a 1650px viewport, 23px of stray horizontal scroll. It also undid the fix above the moment you scrolled right.
- **The tab strip is inset from the page edge** by 37px — one tab gap — so the first tab is spaced from the edge the way the tabs are spaced from each other.
- **Static assets now come from the jar, not a CDN.** All 29 of them — images, icons, Prism files — were already packaged in the jar, but `Endpoints.STATIC_ROOT` was an absolute CDN URL and `staticResources` mounts the tree *at whatever that constant is*, so the route has been unreachable since 1.3.0 and the app served none of them. Nothing noticed, because a missing asset returns the not-found page with a **200** status, indistinguishable from success unless you look at the content type. They are served from `/static` now, with a one-year cache, an ETag, and a `?v=<version>` on every URL so a replaced image is never stranded behind a warm cache.
- **The CDN is now an option, not a dependency.** `STATIC_URL_PREFIX` (env var or `readingbat.site.staticUrlPrefix`) sets the prefix pages emit; point it at a CDN origin and the previous behavior returns with no rebuild. The app keeps serving the files itself either way.
- **`site.webmanifest` icons were broken everywhere.** Root-relative srcs against files that live under `icons/` — 404 from the app, and already 403 on the CDN. Now relative, so they resolve under any prefix.
- **Images were being compressed.** `deflate` declared a condition of its own, which under Ktor's rules opted it out of the default image/video/audio exclusions entirely, and its priority put it ahead of gzip — so every response, PNGs and JPEGs included, went through an encoder with no content-type exclusions. Fixed, and pinned by a test.
- **The suite now tests in two engines.** `PlaywrightTabsTest` asserts both promises — the selected tab covers the divider, and the divider spans the viewport with no overflow — in Chromium *and* WebKit. The hairline was invisible to Chromium at every font size probed, so a Chromium-only test could never have caught it. These are the first WebKit tests in the project.

### Dependencies

Gradle 9.6.1 → 9.7.1 · Ktor 3.5.2 → 3.6.0 · Exposed 1.3.1 → 1.5.0 · Flyway 13.1.0 → 13.7.0 · Kotest 6.2.3 → 6.2.5 · Playwright 1.61.0 → 1.63.0 · Cloud SQL socket factory 1.29.0 → 1.30.0 · Resend 4.13.0 → 4.26.0 · prometheus-proxy 4.0.0 → 4.0.1 · detekt alpha.5 → alpha.6 · buildconfig 6.0.10 → 6.1.1 · versions plugin 0.57.0 → 0.64.0 · zensical 0.0.52 → 0.0.63

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.3.1...3.4.0

---

## v3.3.1 — 2026-08-01

An accessibility, performance, and maintenance release. The headline fix is that answer grading — the single most important thing the app tells a student — was communicated by fill color alone and was never announced to assistive technology. No configuration or upgrade steps are required; this is a drop-in bump from 3.3.0.

### Highlights

- **Answer grading is now perceivable without color or sight.** `checkAnswers` painted each result cell green or red and did nothing else: a screen-reader user received no result at all, and a colorblind user was left comparing two fills that measure **1.36:1** against each other — far below the 3:1 WCAG 2.1 AA non-text minimum, and a 1.4.1 (Use of Color) failure. Result cells now carry `✓ correct` / `✗ try again` text, and the status cell is a `role="status"` / `aria-live="polite"` region announcing `N of M correct.`
- **Controls have accessible names.** Answer inputs gained `aria-label="Return value for <invocation>"`; the like/dislike buttons gained labels with their images marked decorative; and the sign-in modal's close control — a `span` with an `onClick`, unreachable by keyboard — became a real `button`.
- **Text colors now pass AA.** The pass/fail colors met contrast as fills but not as text, so `rb-correct-text` (`#3E862E`) and `rb-wrong-text` (`#ED0000`) were added as separate text tokens and `rb-header` was darkened to `#337E9C`. Re-toning the tokens alone would have changed nothing: `HEADER_COLOR` was being emitted as an inline style on the same elements, so the inline value won. That constant and all 13 call sites are gone.
- **Spinners that were never visible now work.** The like/dislike and admin spinners used `fa-spin`, but Font Awesome is not loaded on those pages. Replaced with a CSS `.rb-spinner` that honors `prefers-reduced-motion`.
- **Images got much lighter.** The four like/dislike PNGs were 1600px wide and render at 30px (**345 KB → 12 KB**), and `nervous`/`panic` moved to JPEG (**~450 KB → ~72 KB**). All six `img` sites gained explicit dimensions, removing layout shift.
- **The generated stylesheet can no longer drift unnoticed.** `static/tailwind.css` is checked in but the Gradle wiring only regenerates it on macOS, so the accessibility pass left it stale — still carrying CSS for classes nothing emits. It has been rebuilt (80,540 → 78,905 bytes), and a new CI workflow now regenerates it and fails if the committed artifact does not match.
- **A design-system record.** `PRODUCT.md`, `DESIGN.md`, and `.impeccable/design.json` capture the product context and the design system the accessibility work was audited against.

### Dependencies

Ktor 3.5.1 → 3.5.2 · Flyway 13.0.0 → 13.1.0 · common-utils 3.2.1 → 3.2.2 · versions plugin 0.54.0 → 0.57.0 · zensical 3.10.2 → 3.10.3 · markdown 0.0.51 → 0.0.52

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.3.0...3.3.1

---

## v3.3.0 — 2026-07-26

A modernization + maintenance release. It adopts Kotlin's experimental collection-literal syntax across the codebase, refreshes dependencies (with major-version bumps to Flyway 13, prometheus-proxy 4.0, and common-utils 3.x), and lands a handful of code-quality cleanups. No configuration or upgrade steps are required — this is a drop-in bump from 3.2.1, and `./gradlew check` is green against the new toolchain.

### Highlights

- **Kotlin collection literals.** Enabled the experimental `-Xcollection-literals` compiler flag and converted 191 call sites across `src` and `test`: `emptyList()` → `[]`, `listOf(...)` → `[...]`, and `mutableListOf(...)` → `[...]` — the latter with an explicit `MutableList<T>` type on the declaration so mutability is never inferred away. The flag scopes to project sources only; the JSR-223 engine that evaluates content DSL files at runtime is unaffected, so DSL content continues to use `listOf()`/`mutableListOf()`.
- **Dokka is warning-free.** Fixed the unresolved `[initProperties]` KDoc link in `ContentDsl.kt` (a `Property` companion member that wasn't in scope) using the fully-qualified custom-link-text form, so the module now generates with zero warnings. The Dokka configuration also moved to a root-level `configureDokka()` helper, and `configureVersions()` moved into an `allprojects {}` block.
- **Code-quality cleanups.** Removed redundant imports of symbols defined within a file's own object/companion (five files), and simplified an early-return conditional in `Intercepts.isBrowsableContentPath` (`if (x) return true; return y` → `return x || y`, behavior-preserving).

### Dependencies

Kotlin 2.4.0 → 2.4.10 · common-utils 2.9.3 → 3.2.1 · prometheus-proxy 3.2.0 → 4.0.0 · Flyway 12.10.0 → 13.0.0 · Kotest 6.2.1 → 6.2.3 · Logback 1.5.18 → 1.5.38 · PostgreSQL driver 42.7.12 → 42.7.13 · Cloud SQL socket factory 1.28.6 → 1.29.0 · Kotlinter 5.5.0 → 5.6.0 · Kover 0.9.8 → 0.9.9

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.2.1...3.3.0

---

## v3.2.1 — 2026-07-03

Maintenance release. A Gradle 9.6.1 upgrade, a routine dependency refresh, and two small build/test polish items. No functional changes to the running server, and no configuration or upgrade steps are required — this is a drop-in bump from 3.2.0.

### Highlights

- **Gradle 9.6.1.** The wrapper moves from 9.5.1 to 9.6.1.
- **Smarter pre-release version filter.** `configureVersions()` now rejects a pre-release candidate only when the *current* dependency is stable, so libraries deliberately tracked on a pre-release line (e.g. the detekt 2.0 alpha) keep surfacing newer pre-releases in `make versions`. The qualifier regex now catches both dash-style (`-alpha`) and dot-style (Netty's `.Beta1`) suffixes while leaving stable classifiers like `-jre` / `.Final` / `-macos` alone, and the `dependencyUpdates` task is marked incompatible with the configuration cache.
- **`TestSupport.forEachAnswer` takes a `suspend` block**, matching the suspend `functionInfo()` call site introduced in 3.2.0.

### Dependencies

Gradle 9.5.1 → 9.6.1 · common-utils 2.9.2 → 2.9.3 · Ktor 3.5.0 → 3.5.1 · Exposed 1.3.0 → 1.3.1 · Kotest 6.2.0 → 6.2.1 · Flyway 12.8.1 → 12.10.0 · PostgreSQL driver 42.7.11 → 42.7.12 · Cloud SQL socket factory 1.28.4 → 1.28.6 · Playwright 1.60.0 → 1.61.0 · detekt 2.0.0-alpha.4 → 2.0.0-alpha.5 · maven-publish 0.36.0 → 0.37.0

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.2.0...3.2.1

---

## v3.2.0 — 2026-06-15

Security-hardening release. A multi-agent security review surfaced 48 confirmed findings (7 high, 19 medium, 22 low); all 48 are addressed here. The headline items close an authentication bypass, an RCE, two IDOR/authorization gaps, and stored/reflected XSS, plus a batch of WebSocket and caching reliability fixes. The 3.1.9-era build/tooling cleanup ships in the same release.

### ⚠️ Upgrade note — `SESSION_SECRET` is now required in production

Session cookies are now signed and encrypted, which means the server **will not start in production without a `SESSION_SECRET`**. Generate one with:

```
openssl rand -hex 32
```

Set it via the `SESSION_SECRET` environment variable. It must be the **same value on every node** (so cookies validate across instances), and **rotating it invalidates all existing sessions** (users must log in again).

### Security highlights

- **Signed + encrypted session cookies.** All three session cookies use `SessionTransportTransformerEncrypt` (AES-128 + HMAC-SHA256). The cookies were previously unsigned plaintext, so the `userId` could be hand-edited for a trivial authentication bypass and full admin/sysadmin takeover.
- **Server-side code injection (RCE) removed.** Python/Kotlin answer checking no longer interpolates the user's response into an evaluated script; list/array answers are parsed and compared directly.
- **Teacher IDOR closed.** Class-management actions (including remove-from-class) now verify class ownership via `ownsClass()`.
- **XSS fixes.** Student answers streamed over WebSockets are HTML-escaped before rendering, and user-controlled names in `confirm()` / `onSubmit` handlers are escaped with `escapeEcmaScript`.
- **OAuth hardening.** Google and GitHub logins require a verified email; GitHub no longer creates blank-email accounts. Login rotates the browser session to prevent fixation.
- **Rate limiting enforced** with a global per-IP limiter (previously installed but never applied); secrets are masked in logs; the operational logging WebSocket requires admin.

### Reliability highlights

- **WebSocket robustness.** Fixed concurrent-modification crashes in the pinger loops, removed a single shared dispatcher that head-of-line-blocked every client, collapsed N+1 blocking JDBC in WS coroutines, and made the answer-dashboard flow drop-oldest under backpressure instead of suspending the submit handler.
- **Caching fixes.** Geo cache now short-circuits the DB, drops its global mutex, stops permanently caching failures, and is size-bounded; a dir-contents cache key mismatch (permanent miss + leak) is fixed; per-user answer-queue channels are bounded by a fixed worker pool.
- **Parser + startup fixes.** Nested-brace Kotlin script conversion, Java invocation ordering, quote-aware Python list parsing, a non-numeric env-var startup crash, and a bounded answer-check loop (no more attacker-triggered `IndexOutOfBoundsException`).
- **`Challenge.functionInfo()` is now `suspend`** — the blocking script eval no longer bridges through `runBlocking` inside request/WS coroutines and runs on `Dispatchers.IO`.

### Build & tooling highlights

- **`/oauth` URL deduped.** New `Endpoints.OAUTH_PREFIX` constant; `OAUTH_LOGIN_*` and `OAUTH_CALLBACK_*` endpoints derive from it, and `Intercepts.publicPrefixes` references the constant instead of a duplicated literal.
- **Allowlist cleanup.** Removed the redundant `"/static/"` entries from `publicPrefixes` / `readinessAllowedPrefixes` (already covered by `"/$STATIC/"`) and the unused `"/css.css"` entry from `publicPaths`.
- **Codecov config.** Added `codecov.yml` with auto project target (1% threshold), informational 70% patch target, ignores for build/generated/test sources, and per-area components (`server`, `dsl`, `pages`, `common`).
- **Toolchain versions in the catalog.** `gradle` and `jvm` keys land in `gradle/libs.versions.toml` so the version catalog is the single source of truth for the build toolchain. `build.gradle.kts` reads the JVM target from `libs.versions.jvm`, and `make upgrade-wrapper` derives the Gradle version from the same place — no more drift between the wrapper, Makefile, and build script.
- **Build-script literal cleanup.** Repeated string literals in the root `build.gradle.kts` (module paths, repo URL, SCM path, project name, secrets-env input key) collapsed into named `val`s.
- **Detekt 2.0 alpha.** Plugin id moves from `io.gitlab.arturbosch.detekt` to `dev.detekt` (1.23.8 → 2.0.0-alpha.3). Imports updated, the report block switches to `checkstyle.required` / `markdown.required`, and `config/detekt/detekt.yml` is migrated (obsolete `build:` block removed; `LongParameterList.functionThreshold` / `constructorThreshold` renamed to `allowedFunctionParameters` / `allowedConstructorParameters`).
- **Kotlin serialization plugin wired explicitly.** `readingbat-core/build.gradle.kts` now applies `libs.plugins.kotlin.serialization` via the catalog alias so the compiler plugin is in effect for the subproject (root keeps the `apply false` declaration).
- **Makefile tightening.** New `make help` target prints a self-documenting index of every target with a `## description` annotation, and a bare `make` invokes it. `make lint` now runs Kotlinter and detekt in a single Gradle invocation instead of double-running detekt via a prerequisite. The inline Python in `make coverage-packages` moves to `scripts/coverage_packages.py`. Inline `ifeq` version guards become explicit prerequisite targets (`_check-gpg-env`, `_require-version`, `_require-gradle-version`), and `$GPG_SIGNING_KEY_ID` is properly quoted in the signing block.

### Dependencies

common-utils → 2.9.2 · detekt → 2.0.0-alpha.4 · HikariCP → 7.1.0 · Kotest → 6.2.0 · prometheus-proxy → 3.2.0

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.8...3.2.0

---

## v3.1.8 — 2026-05-04

Hot-fix for DigitalOcean App Platform deploys: the 3.1.7 readiness gate returned `503` for user-facing paths during the loading window, but DO's edge router substitutes its own body for upstream 5xx responses, so the `ContentLoadingPage` HTML never reached the browser.

### Highlights

- **Readiness response is now `200 OK`.** The loading-page response status flips from `503 Service Unavailable` to `200 OK`. The page's `meta http-equiv="refresh"` and the `Retry-After: 5` header still drive automatic client retries, but DO no longer treats the response as a failed upstream and substitutes its own page.
- **`Cache-Control: no-store` on the loading page.** Prevents intermediate proxies and browser caches from serving the loading page after content is ready.
- **Health-check guidance.** `docs/digitalocean-notes.txt` now documents pointing the App Platform HTTP health check at `/ping` so the instance stays healthy through cold starts.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.7...3.1.8

---

## v3.1.7 — 2026-05-04

Background DSL content loading and a readiness gate so platform health checks pass during cold starts.

### Highlights

- **Non-blocking startup.** `Application.module()` no longer waits for `readContentDsl(...)` before returning. The DSL load runs on `Dispatchers.IO`, so the Ktor engine starts serving immediately and `/ping` is reachable from the first second of the deploy. This fixes DigitalOcean (and similar platforms) timing out the deployment health check while GitHub-backed content is still being fetched and evaluated.
- **Loading page.** A new `Plugins`-phase interceptor in `Intercepts.kt` returns `503 Service Unavailable` with `Retry-After: 5` and a cached `ContentLoadingPage` for any user-facing path until the first DSL load completes. The page meta-refreshes every 5 seconds, so browsers automatically pick up the site once content is ready. A small allowlist (`/ping`, `/static/*`, favicon, robots, ktor shutdown) stays available throughout startup.
- **Heartbeat warnings.** A 10-second polling loop logs `Content not loaded after Ns` until the load finishes — useful for spotting deploys where the DSL evaluation has stalled or failed. Replaces the old one-shot `STARTUP_DELAY_SECS` warning.
- **Encapsulated readiness flag.** `ReadingBatServer.contentReadCount` is now private; the interceptor uses `isContentReady: Boolean` and the admin diagnostics page uses `contentLoadCount: Int`. `Property.STARTUP_DELAY_SECS` and its `application-test.conf` / `application-travis.conf` entries are removed.
- **Revert of the 3.1.6 health-route split.** `/ping` is folded back into `adminRoutes`; the new readiness gate makes the early `healthRoutes` registration unnecessary.
- **Test coverage.** New `ContentLoadingPageTest` pins down the rendered HTML and the lazy-cache invariant, and `ContentReadinessInterceptorTest` drives the gate end-to-end through Ktor `testApplication` (blocked path → 503 + loading page; allowlisted paths → 200; post-`markContentLoaded()` → handler reached).
- **Makefile.** New `clean-all` target runs `clean` + `clean-docs` and wipes the per-project `.gradle` caches.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.6...3.1.7

---

## v3.1.6 — 2026-05-03

Health-check routing fix, build-script polish, and a Kover patch bump.

### Highlights

- **Health route registered early.** The `/ping` endpoint is now split out of `adminRoutes` into a dedicated `healthRoutes` function and wired into `Application.module()` before `readContentDsl(...)` runs. Liveness/readiness probes succeed while GitHub-backed content is still loading, so platforms that gate traffic on `/ping` no longer black-hole during cold starts. `TestSupport` mirrors the new registration order.
- **`releaseDate` fallback.** `releaseDate` resolution in `readingbat-core/build.gradle.kts` now falls back to today's date when the gradle property is missing or blank, instead of failing the build. The corresponding `releaseDate=` line was dropped from `gradle.properties`.
- **Build-script polish.** Hoisted the `DokkaExtension` import and added explicit types in `readingbat-core/build.gradle.kts` to keep the file readable as it grows.
- **Kover 0.9.8.** Patch bump from 0.9.1.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.5...3.1.6

---

## v3.1.5 — 2026-05-03

Gradle 9.5.0 upgrade, Kover code coverage, Codecov integration, and a focused round of build-script hardening.

### Highlights

- **Gradle 9.5.0.** Wrapper upgraded; `foojay-resolver-convention` bumped to 1.0.0. Configuration cache and parallel project execution are now enabled by default (`org.gradle.configuration-cache=true`, `org.gradle.parallel=true`).
- **Kover + Codecov.** New `org.jetbrains.kotlinx.kover` plugin (0.9.1) applied across subprojects with aggregated reports at the root. CI now runs `./gradlew build koverXmlReport` and uploads `build/reports/kover/report.xml` via `codecov-action@v5`. New `make coverage`, `make coverage-html`, and `make coverage-verify` targets.
- **Build-script hardening.** Secrets loading from `secrets/secrets.env` now goes through a proper `ValueSource` registered as a task input on `Test`/`JavaExec`, so config-cache and up-to-date checks invalidate when secrets change. `dependencyUpdates` rejection regex anchored on separators to avoid false positives. `mustRunAfter("clean")` restored on `build`. Lazy `provider { project.description }` restored so subproject POMs publish a non-empty `<description>`.
- **`gradle.properties` consolidation.** `group`, `version`, and `releaseDate` moved out of the build script and into `gradle.properties` as the source of truth; `-PoverrideVersion=...` overrides on the CLI. The two `subprojects {}` blocks were merged.
- **Dependency bumps.** `prometheus-proxy` 3.1.1, `common-utils` 2.8.2, `flyway` 12.5.0, `postgres` 42.7.11, `versions` plugin 0.54.0. Catalog cleanup: dropped unused `kotlin-css`, renamed `java-scripting` version key to `java-scriptengine` to match the artifact, restored the kebab-case `simple-client` alias, and added a `kotest` bundle.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.4...3.1.5

---

## v3.1.4 — 2026-04-25

Build modernization, dependency bumps, and frontend test migration from Cypress to Playwright.

### Highlights

- **Build refactor.** Repository declarations centralized in `settings.gradle.kts` with `FAIL_ON_PROJECT_REPOS`. Root `build.gradle.kts` now scopes Kotlin, publishing, lint, and test configuration per-subproject via small helper functions, making each subproject's build behavior easier to reason about.
- **Dependency bumps.** Kotlin 2.3.21, Ktor 3.4.3, Exposed 1.2.0, Kotest 6.1.11, Kotlinter 5.4.2, Dokka 2.2.0, Postgres 42.7.10, Hikari 7.0.2, Flyway 12.4.0, Playwright 1.59.0, common-utils 2.8.1, plus other minor bumps. Unused entries removed from the version catalog.
- **Playwright migration.** Replaced legacy Cypress example specs, integration tests, fixtures, and `package.json` with Kotlin-based Playwright tests (`PlaywrightAuthTest`, `PlaywrightEndpointTest`) running under Kotest.
- **Cleanup.** Dropped unused `EmailUtils.kt` and `Emailer.kt`.

**Full Changelog**: https://github.com/readingbat/readingbat-core/compare/3.1.3...3.1.4

---

For history prior to 3.1.6, see [CHANGELOG.md](CHANGELOG.md).
