# ReadingBat Core

[![GitHub release](https://img.shields.io/github/v/release/readingbat/readingbat-core?logo=github)](https://github.com/readingbat/readingbat-core/releases)
[![Maven Central](https://img.shields.io/maven-central/v/com.readingbat/readingbat-core?logo=apachemaven)](https://central.sonatype.com/artifact/com.readingbat/readingbat-core)
[![Tests](https://github.com/readingbat/readingbat-core/actions/workflows/test.yml/badge.svg)](https://github.com/readingbat/readingbat-core/actions/workflows/test.yml)
[![Tailwind CSS](https://github.com/readingbat/readingbat-core/actions/workflows/tailwind-css.yml/badge.svg)](https://github.com/readingbat/readingbat-core/actions/workflows/tailwind-css.yml)
[![Docs](https://github.com/readingbat/readingbat-core/actions/workflows/docs.yml/badge.svg)](https://readingbat.github.io/readingbat-core/)
[![CodeQL](https://github.com/readingbat/readingbat-core/actions/workflows/github-code-scanning/codeql/badge.svg)](https://github.com/readingbat/readingbat-core/actions/workflows/github-code-scanning/codeql)
[![zizmor](https://github.com/readingbat/readingbat-core/actions/workflows/zizmor.yml/badge.svg)](https://github.com/readingbat/readingbat-core/actions/workflows/zizmor.yml)
[![codecov](https://codecov.io/gh/readingbat/readingbat-core/branch/master/graph/badge.svg)](https://codecov.io/gh/readingbat/readingbat-core)
[![Kotlin](https://img.shields.io/badge/dynamic/toml?url=https%3A%2F%2Fraw.githubusercontent.com%2Freadingbat%2Freadingbat-core%2Fmaster%2Fgradle%2Flibs.versions.toml&query=%24.versions.kotlin&label=Kotlin&color=7F52FF&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![JVM](https://img.shields.io/badge/dynamic/toml?url=https%3A%2F%2Fraw.githubusercontent.com%2Freadingbat%2Freadingbat-core%2Fmaster%2Fgradle%2Flibs.versions.toml&query=%24.versions.jvm&label=JVM&color=ED8B00&logo=openjdk&logoColor=white)](https://adoptium.net/)
[![Ktor](https://img.shields.io/badge/dynamic/toml?url=https%3A%2F%2Fraw.githubusercontent.com%2Freadingbat%2Freadingbat-core%2Fmaster%2Fgradle%2Flibs.versions.toml&query=%24.versions.ktor&label=Ktor&color=087CFA&logo=ktor&logoColor=white)](https://ktor.io/)
[![Gradle](https://img.shields.io/badge/dynamic/toml?url=https%3A%2F%2Fraw.githubusercontent.com%2Freadingbat%2Freadingbat-core%2Fmaster%2Fgradle%2Flibs.versions.toml&query=%24.versions%5B%22gradle-wrapper%22%5D&label=Gradle&color=02303A&logo=gradle&logoColor=white)](https://gradle.org/)
[![ktlint](https://img.shields.io/badge/ktlint%20code--style-%E2%9D%A4-FF4081)](https://pinterest.github.io/ktlint/)
[![License](https://img.shields.io/github/license/readingbat/readingbat-core)](LICENSE)

A Kotlin-based framework for creating interactive programming challenges and educational content, powering the
[ReadingBat](https://readingbat.com) platform for teaching Java, Kotlin, and Python programming concepts.

📖 **Documentation:** <https://readingbat.github.io/readingbat-core/>

## 🚀 Features

- **Multi-Language Support**: Create challenges for Java, Kotlin, and Python
- **Interactive DSL**: Expressive domain-specific language for defining programming exercises
- **Web-Based Platform**: Built on Ktor with real-time WebSocket updates
- **User Management**: Complete authentication system with class/teacher support
- **Progress Tracking**: Detailed analytics and progress monitoring
- **Security**: Signed + encrypted session cookies, per-IP rate limiting, verified-email OAuth, and class-ownership authorization
- **Self-Contained Deployment**: Images, icons, and syntax-highlighting assets ship inside the jar and are served by the app — a CDN is optional, not required
- **Accessible by Default**: Answer results are announced via live regions and labeled with text, never signalled by color alone; controls carry accessible names and text meets WCAG 2.1 AA contrast
- **Scalable Architecture**: Multi-server deployment ready with database persistence
- **Observable**: Prometheus application and JVM metrics, and a startup check that an out-of-memory error will leave a heap dump behind

## 🏗️ Architecture

ReadingBat Core is built using modern Kotlin technologies:

- **Web Framework**: Ktor 3.6.3 with CIO engine
- **Database**: PostgreSQL through the PostgreSQL JDBC driver, with Exposed ORM (`exposed-kotlin-datetime`) and HikariCP connection pooling
- **Authentication**: OAuth (GitHub, Google, verified-email required) with signed + encrypted session cookies
- **Script Execution**: JSR-223 scripting engines for safe code evaluation
- **Build System**: Gradle 9.8 with Kotlin DSL, multi-module structure, and configuration cache enabled
- **Static Assets**: Served from the jar at `/static` with long-lived cache headers; `STATIC_URL_PREFIX` can point pages at a CDN instead
- **Serialization**: kotlinx.serialization for JSON processing
- **Testing**: Kotest framework with Playwright for E2E testing, run in Chromium and WebKit

## 📁 Project Structure

```
readingbat-core/
├── readingbat-core/          # Main application module
│   ├── src/main/kotlin/
│   │   └── com/readingbat/
│   │       ├── dsl/          # Content DSL and challenge types
│   │       ├── pages/        # HTML page generation
│   │       ├── server/       # Core server infrastructure
│   │       ├── posts/        # Form handling
│   │       └── common/       # Shared utilities
│   └── src/main/resources/   # Configuration and static assets
├── readingbat-kotest/        # Testing utilities module
├── docs/                     # Documentation
└── sql/                      # Database migration scripts
```

## 🚦 Quick Start

### Prerequisites

- Java 17+
- Docker (for PostgreSQL)

### Development Setup

1. **Clone the repository**
   ```bash
   git clone https://github.com/readingbat/readingbat-core.git
   cd readingbat-core
   ```

2. **Start the local database**
   ```bash
   make db-start
   ```

   This starts PostgreSQL 18 in a Docker container named `readingbat`, on `localhost:5432`, with its data in
   `~/docker/volumes/readingbat-18`. It creates the `readingbat` database if it is missing, and applies any new
   migrations. Set `DBMS_PASSWORD=docker` for `make run`; the other `DBMS_*` defaults already name this database.
   - `make db-stop` stops the container and keeps the data.
   - `make db-reset` drops the database and creates it again, migrated. Its data is lost.
   - If another container uses port 5432, run `make db-start DB_PORT=5434`, say, and set `DBMS_URL` to match.

3. **Build and run**
   ```bash
   make build    # or ./gradlew build -xtest
   make run      # or ./gradlew run
   ```

4. **Open browser**
   Navigate to `http://localhost:8080`

### Environment Configuration

Create application configuration file or set environment variables:

```bash
# Database
export DBMS_URL="jdbc:postgresql://localhost:5432/readingbat"
export DBMS_USERNAME="postgres"
export DBMS_PASSWORD="docker"

# Security: secret used to sign and encrypt session cookies.
# Required in production (the server refuses to start without it); optional in local
# development, where an insecure built-in default is used. Generate a strong random value with:
#   openssl rand -hex 32
export SESSION_SECRET="$(openssl rand -hex 32)"

# Optional: OAuth (auto-configured when credentials are present)
export GITHUB_OAUTH="your_github_token"
export IPGEOLOCATION_KEY="your_geo_key"

# Optional: serve static assets from a CDN instead of from the jar.
# Defaults to /static, i.e. served by the app itself.
export STATIC_URL_PREFIX="https://static.example.com"
```

> **`SESSION_SECRET`** keys the HMAC signature and AES encryption applied to the authentication and
> session cookies. In production it must be set or startup is aborted; in a multi-server deployment
> every node must share the **same** value. Changing it invalidates all existing cookies, so users
> are signed out once after a rotation.

## 🛠️ Development Commands

### Build & Test

```bash
make help               # Self-documenting index of every Makefile target
make build              # Build project (skip tests)
make tests              # Run unit tests
make ci                 # Run the GitHub CI checks locally (CSS, build and tests, zizmor, docs)
make lint               # Kotlinter (ktlint) + detekt static analysis
make zizmor             # Audit GitHub Actions workflows with zizmor
make advisories         # Check the shipped libraries against security advisories (uses gh, which must be logged in)
make versions           # List the dependencies with newer versions, and any that could not be checked
make versions-all       # The full dependency report, up-to-date dependencies included
make coverage           # Generate Kover HTML coverage report
make coverage-verify    # Enforce coverage thresholds via Kover
make coverage-packages  # Per-package coverage breakdown from the XML report
```

### Database Operations

```bash
make db-start       # Start the local PostgreSQL container, and create and migrate its database
make db-stop        # Stop it, keeping its data
make db-reset       # Drop its database and create it again, migrated
make dbmigrate      # Run database migrations
make dbinfo         # Show migration status
make dbclean        # Drop all objects in the database on localhost:5432 via Flyway
make dbvalidate     # Validate applied migrations against scripts
```

The first three work only on the local container, whatever `DBMS_URL` says. The others use the database that
`DBMS_URL`, `DBMS_USERNAME`, and `DBMS_PASSWORD` name, in `secrets/secrets.env` or the shell, and without them the
local one. `make dbclean` refuses any address but `localhost:5432`, since another port can be a tunnel to production,
and refuses to run while a `FLYWAY_*` variable or `flyway.*` property is set, since those can name another database.

### Running & Deployment

```bash
make run            # Run development server
make uberjar        # Create standalone JAR
make uber           # Build and run JAR
```

`make run` and `make uber` both start the JVM with `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=build`,
so a local run that dies of an OOM leaves a heap dump in `build/`.

### Testing

```bash
make tests          # Run all tests
```

### Publishing

```bash
make publish-local            # Publish to the local Maven repository
make publish-local-snapshot   # Publish a -SNAPSHOT to the local Maven repository
make publish-snapshot         # Publish a signed -SNAPSHOT to Maven Central
make publish-maven-central    # Publish and release a signed version to Maven Central
make release-check            # Fail unless this checkout is fit to publish the version (publishes nothing)
make release-prs              # List the pull requests merged since the last release; fail unless their commits are signed
make release                  # Gate, build, test, publish to Maven Central (asks first), push the tag, move master
make release-promote          # Fast-forward master to the release (make release runs it last)
```

Pull requests go to `develop`; `master` holds the last release, and the docs site deploys from it (see Branches in
`AGENTS.md`). To release, merge the version bump in `gradle.properties` along with a dated section for the version in
`CHANGELOG.md`, `RELEASE_NOTES.md`, and the docs site's `release-notes.md`, each ending with a link that compares the
previous release with the new one, into `develop`. Then run `make release` from an up-to-date `develop` with Docker
running. It starts with `make release-check`, which fails unless the checkout is clean, matches `origin/develop`, and
holds all of `origin/master`, the release notes are in place, every CI check has passed for the commit, every pull
request merged since the last release has commits signed by an allowed key (`make release-prs`; see Signed commits in
`AGENTS.md`), and Maven Central doesn't have the version yet. It then runs `make advisories`, the
build, and the tests, lists those pull requests again, and asks before publishing anything. It publishes
`readingbat-core` and `readingbat-kotest` to Maven Central, pushes the version's signed tag, fast-forwards `master` to
the release, which deploys the docs site, and prints the command that creates the GitHub release from
`RELEASE_NOTES.md`:

```bash
make -s release-notes | gh release create <version> --verify-tag --title v<version> --notes-file -
```

The Maven Central targets, and so the release targets, run only on macOS, because they read their secrets from the keychain rather than from a
file:

- **Signing key.** `GPG_SIGNING_KEY_ID` must name a secret key in your GPG keyring, and the key's passphrase must be in
  the keychain entry `gradle-signing-password` (account `gpg-signing`).
- **Maven Central credentials.** A user token's name and password, generated at
  [central.sonatype.com](https://central.sonatype.com), go in the entries `maven-central-username` and
  `maven-central-password` (account `maven-central`). Add each one once. `security` prompts for the value, so it stays
  out of your shell history, and running the same command again replaces a rotated token:

  ```bash
  security add-generic-password -a maven-central -s maven-central-username -U -w
  security add-generic-password -a maven-central -s maven-central-password -U -w
  ```

Before Gradle starts, both targets check for every entry and stop with an error naming any that is missing, without
printing a value. The credentials reach only the publishing command, as the `mavenCentralUsername` and
`mavenCentralPassword` Gradle properties, so delete any copies from `~/.gradle/gradle.properties`, which every Gradle
build on the machine reads.

## 🎯 Creating Content

ReadingBat uses a powerful DSL for creating programming challenges:

```kotlin
readingBatContent {
  java {
    group("Warm-Up") {
      packageName = "com.readingbat.java.warmup"

      challenge("simple_addition") {
        returnType = IntType
        description = "Return the sum of two integers"

        function("addTwo(int a, int b)") {
          returnType = IntType
          addToCorrectAnswers(1 + 2, 3 + 4, 5 + 6)
        }
      }
    }
  }
}
```

See the [template repository](https://github.com/readingbat/readingbat-template) for complete examples.

## 🏗️ Deployment

### Local Development

```bash
# Using Docker Compose
docker-compose up -d postgres
make run
```

### Production Deployment

ReadingBat Core supports multiple deployment targets:

- **Heroku**: Uses `Procfile` and Heroku Postgres
- **Google Cloud Run**: Cloud SQL integration with connection pooling
- **Digital Ocean**: App Platform with managed PostgreSQL
- **Docker**: Containerized deployment with environment configuration

Required environment variables for production:

- `DBMS_URL`, `DBMS_USERNAME`, `DBMS_PASSWORD`
- `SESSION_SECRET` — **required**; signs and encrypts session cookies. Generate with
  `openssl rand -hex 32` and use the **same value across all nodes**. The server will not start
  without it, and rotating it invalidates existing sessions (users are logged out once).
- `PROMETHEUS_PROXY` — *optional*; the Prometheus proxy the embedded agent connects to, with
  `PROMETHEUS_AGENT_TOKEN` if the proxy asks for one. The agent stays off without it. The
  `prometheus-proxy.agent` section of `application.conf` holds the rest of its settings.
  `AGENT_ENABLED` is retired, and the server will not start while it is `true`.
- `STATIC_URL_PREFIX` — *optional*; defaults to `/static`, serving images and icons from the jar.
  Set it to a CDN origin to serve them from there instead. The app serves them either way.
- `JAVA_TOOL_OPTIONS` — *optional but recommended*:
  `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<writable dir>`. The flags cost nothing until an
  OOM and are the only way to learn what was holding memory when one happens. Point the path at a
  volume that outlives the process — a container restart otherwise takes the dump with it. The
  server logs at startup whether dumps are enabled.

## 🧪 Testing

### Unit Tests

```bash
./gradlew test  # Run Kotest unit tests
```

### End-to-End Tests

```bash
# Playwright-based browser tests run as part of the Kotest suite
./gradlew :readingbat-core:test
```

## 📊 Monitoring & Metrics

ReadingBat Core includes comprehensive monitoring:

- **Prometheus Metrics**: Application metrics plus JVM heap, GC, thread, and class-loading metrics
  (Prometheus Java client 1.x), served through a Prometheus proxy by the agent the server embeds, at the
  `readingbat_metrics` path unless `prometheus-proxy.agent.path` names another
- **Heap Dumps on OOM**: The server logs at startup whether an `OutOfMemoryError` will write a heap
  dump, and warns when it will not (see `JAVA_TOOL_OPTIONS` above)
- **Request Tracking**: Detailed request logging and timing for logged-in users (anonymous visitors and bots are not recorded)
- **User Analytics**: Challenge completion and progress tracking
- **Database Monitoring**: Connection pool and query performance

## 📚 Related Projects

- **[Documentation site](https://readingbat.github.io/readingbat-core/)**: DSL, configuration, server, testing guides, and release notes
- **[ReadingBat Template](https://github.com/readingbat/readingbat-template)**: Template for creating custom content

## 📄 License

Licensed under the Apache License, Version 2.0. See [LICENSE](LICENSE) for details.

---

**ReadingBat Core** - Making programming education interactive and engaging through hands-on challenges.
