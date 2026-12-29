---
icon: lucide/settings
---

# Configuration

ReadingBat uses a dual-layer configuration system where settings can come from
HOCON config files or environment variables. Environment variables take precedence
when both are defined.

## Configuration Layers

```mermaid
graph LR
    A[application.conf<br>HOCON Properties] --> C{Merged Config}
    B[Environment Variables] --> C
    C --> D[Application]
    B -.->|overrides| A
```

1. **HOCON Properties** (`Property` sealed class) -- Read from `application.conf` via Ktor's config system
2. **Environment Variables** (`EnvVar` enum) -- Override HOCON values when defined

## HOCON Properties

Properties are defined as singleton objects in the `Property` sealed class. They are
initialized from `application.conf` during application startup via `assignProperties()`.

### Reading Properties

```kotlin
--8<-- "ConfigurationExamples.kt:reading_properties"
```

### Property Categories

| Category | Properties | Description |
|----------|-----------|-------------|
| **Content DSL** | `DSL_FILE_NAME`, `DSL_VARIABLE_NAME`, `CONTENT_CHECK_INTERVAL_MINS` | Content loading configuration |
| **Site** | `IS_PRODUCTION`, `IS_TESTING`, `DBMS_ENABLED` | Runtime behavior flags |
| **Database** | `DBMS_URL`, `DBMS_DRIVER_CLASSNAME`, `DBMS_USERNAME`, `DBMS_PASSWORD` | PostgreSQL connection settings |
| **OAuth** | `GITHUB_OAUTH_CLIENT_ID`, `GOOGLE_OAUTH_CLIENT_ID` | OAuth provider credentials |
| **Script Pools** | `JAVA_SCRIPTS_POOL_SIZE`, `KOTLIN_SCRIPTS_POOL_SIZE` | JSR-223 engine pool sizes |
| **Monitoring** | `ANALYTICS_ID`, `PROMETHEUS_URL`, `GRAFANA_URL` | Observability configuration |
| **Static Assets** | `STATIC_URL_PREFIX` | Where pages point for images, icons, and Prism files |

### HOCON Configuration File

Properties are read from `application.conf` using Ktor's configuration system.
Here's a typical structure:

```hocon
readingbat {
  site {
    production = false
    dbmsEnabled = false
    multiServerEnabled = false
    # Keeps the evaluated content in the DBMS, so that a restart serves it right away
    contentCachingEnabled = false
    googleAnalyticsId = ""
    # Defaults to /static, i.e. served from the app's own jar. Point it at a CDN origin to serve
    # the assets from there instead; the app keeps serving them at /static either way.
    staticUrlPrefix = "/static"
  }

  content {
    fileName = "src/Content.kt"
    variableName = "content"
    # Minutes between checks for changed content; 0 checks only at startup
    checkIntervalMins = 10
  }

  scripts {
    javaPoolSize = 5
    kotlinPoolSize = 5
    pythonPoolSize = 5
  }
}

dbms {
  driverClassName = "org.postgresql.Driver"
  jdbcUrl = "jdbc:postgresql://localhost:5432/readingbat"
  username = "postgres"
  password = ""
  maxPoolSize = 10
  maxLifetimeMins = 30
}
```

### Stored Content

With `contentCachingEnabled` and `dbmsEnabled` both `true`, the server keeps its evaluated content in the
database: every group and challenge, with its source and its answers. A restart serves that content
without running a script or waiting for GitHub, and then checks whether it is out of date. It is when any
of these has changed:

- a file or directory that the content uses in a GitHub repo, at the repo's newest commit
- the DSL file that `content.fileName` names
- the readingbat-core version

The server then builds the new content in the background, evaluating only the challenges whose source or
settings changed, and switches to it once it is complete. A new readingbat-core version evaluates all of
them. The check runs again every `content.checkIntervalMins` minutes, so a push to a content repo reaches
the site without a restart.

If a `Content.kt` or a repo fails to load, the server logs the error, counts it in the
`content_build_failed_count` metric, and keeps serving what it has. It tries the same commits again after
an hour, or at the next check if GitHub couldn't be reached.

A challenge that can't be evaluated, because its script fails or takes over two minutes, doesn't hold up the
rest. The new content goes live, and that challenge keeps its old version, source and answers, until a push
fixes it. The server logs the error and counts it in the `challenge_evaluation_failed_count` metric, and the
admin page names the challenges kept in an old version. A new challenge has no old version, so its page says
that it is unavailable. The same goes for every challenge when content isn't stored.

The system admin page has a button for each of these:

- **Check for New Content** runs the check at once, so a push doesn't have to wait for the next one.
- **Reset ReadingBat Content** builds everything again and evaluates every challenge, changed or not. Use it
  if stored answers look wrong, or for content that isn't stored, which the check can't compare.

!!! warning "A push to a content repo runs on the server"
    A `Content.kt` and its challenges are code, and the server runs them. With the check on, a push to any
    included repo runs within minutes instead of at the next restart.

Create the table with `make dbmigrate` before starting a version that needs it, as the role the server signs
in with, so that it owns the table. Without the table, the server logs a warning and builds its content at
every start. Set `GITHUB_OAUTH` to a GitHub token for the checks: without one, GitHub
allows 60 calls an hour from an address, and each check makes one for each repo.

Content with a group in local files isn't stored, because no commit says when it changed.

### Prometheus Agent

The server embeds the [Prometheus Proxy](https://prometheus-proxy.com) agent with its
[Ktor plugin](https://prometheus-proxy.com/ktor-plugin/). The agent connects out to a Prometheus
proxy and serves the server's metrics registry in-process at a proxy path, so Prometheus scrapes the
proxy and the server opens no metrics port. It starts once the server has started, and only when a
proxy is set: without one, as on a developer's machine, it stays off and the server runs on.

Its settings are the `prometheus-proxy.agent` section of `application.conf`:

```hocon
prometheus-proxy.agent {
  # The proxy, as host or host:port (port 50051 by default). PROMETHEUS_PROXY replaces it.
  proxy = "metrics.example.com"
  # Replicas register the same paths, and the proxy joins their results
  consolidated = true
  # Where the server's metrics are served; readingbat_metrics unless set
  path = readingbat_metrics
  # The agent's own metrics, read in-process; off without a path
  metrics-proxy-path = readingbat_agent_metrics
  # How long the server's shutdown waits for the agent's stop; 5s unless set, so the server
  # can still drain its requests inside a platform's shutdown window, such as Cloud Run's 10s
  stop-timeout = 5s
  # Other targets the agent scrapes over HTTP
  paths = [
    { path = jmx_metrics, url = "http://localhost:8081/metrics" }
  ]
}
```

The environment replaces the section's connection settings, so secrets stay out of the file:

| Variable | Description | Sensitive |
|----------|-------------|-----------|
| `PROMETHEUS_PROXY` | The proxy the agent connects to; the agent stays off without it or `proxy` | No |
| `PROMETHEUS_AGENT_TOKEN` | The token the agent presents to the proxy | Yes |
| `PROMETHEUS_PROXY_CERT` | The PEM certificate the proxy's TLS certificate is signed with | No |
| `PROMETHEUS_PROXY_AUTHORITY` | The name the proxy's certificate was issued to, with `PROMETHEUS_PROXY_CERT` | No |

The agent also reads the standalone agent's own variables, such as `PROXY_HOSTNAME` and
`AGENT_TOKEN`, which take precedence over the section. The
[Ktor plugin's page](https://prometheus-proxy.com/ktor-plugin/) lists every
key.

Every metric carries an `agent_id` label, the server process's id, which tells apart the replicas
whose series a consolidated path joins.

!!! warning "The old `agent` section is retired"
    Before the plugin, the server started the agent itself, from the `agent` section, when
    `agent.enabled` or `AGENT_ENABLED` was true. The plugin reads none of that section, so startup
    now fails while either is still `true`. Move `agent.proxy.hostname` to `proxy` (or
    `PROMETHEUS_PROXY`), `agent.consolidated` to `consolidated`, and each `agent.pathConfigs` entry
    to `paths`. Then remove `agent.enabled` and `AGENT_ENABLED`. The server's own metrics need no
    `paths` entry: they are served at `path`. Set `path = agent_metrics` to keep a Prometheus job
    that scrapes the old path.

## Environment Variables

Environment variables are defined in the `EnvVar` enum. They override HOCON config
values and are useful for deployment-specific settings.

### Using Environment Variables

```kotlin
--8<-- "ConfigurationExamples.kt:env_var_usage"
```

### Override Pattern

The standard pattern combines both systems -- the environment variable takes
precedence when defined:

```kotlin
--8<-- "ConfigurationExamples.kt:env_overrides_property"
```

### Available Environment Variables

| Variable | Description | Sensitive |
|----------|-------------|-----------|
| `DBMS_URL` | Database JDBC URL, e.g. `jdbc:postgresql://host:port/readingbat?sslmode=require` (pgjdbc-ng's `jdbc:pgsql:` form is rejected at startup) | Yes |
| `DBMS_DRIVER_CLASSNAME` | JDBC driver class; defaults to `org.postgresql.Driver` | No |
| `DBMS_USERNAME` | Database username | No |
| `DBMS_PASSWORD` | Database password | Yes |
| `GITHUB_OAUTH_CLIENT_ID` | GitHub OAuth client ID | No |
| `GITHUB_OAUTH_CLIENT_SECRET` | GitHub OAuth client secret | Yes |
| `GOOGLE_OAUTH_CLIENT_ID` | Google OAuth client ID | No |
| `GOOGLE_OAUTH_CLIENT_SECRET` | Google OAuth client secret | Yes |
| `IPGEOLOCATION_KEY` | IP geolocation API key; request logging, which records logged-in users only, is off without it | Yes |
| `CONTENT_CHECK_INTERVAL_MINS` | Minutes between checks for changed content (default 10); `0` checks only at startup | No |
| `GITHUB_OAUTH` | GitHub token for reading the content repos; see [Stored Content](#stored-content) | Yes |
| `STATIC_URL_PREFIX` | URL prefix for static assets (default `/static`) | No |
| `JAVA_TOOL_OPTIONS` | JVM flags; set `-XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=<dir>` | No |
| `AGENT_ENABLED` | Retired: startup fails while it is `true`. See [Prometheus Agent](#prometheus-agent) | No |
| `REDIRECT_HOSTNAME` | Hostname for redirects | No |
| `OAUTH_CALLBACK_URL_PREFIX` | OAuth callback URL prefix | No |

!!! tip "Sensitive Value Masking"
    Sensitive environment variables (passwords, API keys, secrets) include a
    `maskFunc` that obfuscates their values in log output. For example,
    `DBMS_PASSWORD` shows only the first character followed by asterisks.

## Secrets

Secrets are loaded from `secrets/secrets.env` (not committed to version control).
The root `build.gradle.kts` `configureSecrets()` function reads this file and
injects values as environment variables into `JavaExec` and `Test` tasks.

Create your secrets file:

```bash
# secrets/secrets.env
SESSION_SECRET=<openssl rand -hex 32>
DBMS_PASSWORD=my-database-password
GITHUB_OAUTH_CLIENT_SECRET=ghp_xxxxxxxxxxxx
GOOGLE_OAUTH_CLIENT_SECRET=GOCSPX-xxxxxxxxxxxx
```

!!! warning "`SESSION_SECRET` is required in production"

    Session cookies are signed and encrypted (AES-128 + HMAC-SHA256), so a
    `SESSION_SECRET` **must** be set in production — the server will not start
    without it. Generate one with `openssl rand -hex 32`, use the **same value on
    every node** (so cookies validate across instances), and note that **rotating
    it invalidates all existing sessions** (users must log in again).

## Property Initialization

Properties are initialized during application startup in `Application.module()`:

1. `assignProperties()` iterates through `Property.initProperties()`
2. Each property's `initFunc` reads the HOCON config and/or environment variable
3. `assignInitialized()` marks the system as ready
4. Reading an uninitialized property with `errorOnNonInit=true` throws an error
