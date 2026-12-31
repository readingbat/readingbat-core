import org.jetbrains.dokka.gradle.DokkaExtension
import java.time.LocalDate
import java.time.format.DateTimeFormatter

plugins {
  application
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.buildconfig)
}

description = "Ktor web server, DSL engine, and database layer for ReadingBat programming challenges"

application {
  mainClass = "TestMain"
  // Capture the evidence if a local run dies of an OOM: without a dump there is no record of what
  // was holding memory.
  applicationDefaultJvmArgs = listOf("-XX:+HeapDumpOnOutOfMemoryError", "-XX:HeapDumpPath=build")
}

dependencies {
  implementation(libs.serialization)

  // email-utils brings in resend-java for its ResendService, which ReadingBat doesn't use. The Email
  // type it also provides doesn't reference Resend. A dependency-level exclude is written to the
  // published POM, so consumers don't get the jar either.
  api(libs.bundles.common.utils) {
    exclude(group = "com.resend", module = "resend-java")
  }
  implementation(libs.prometheus.proxy)
  // The agent embedded in the app: started and stopped with it, serving its metrics registry in-process
  implementation(libs.prometheus.proxy.ktor)

  // The SLF4J backend. prometheus-proxy brought it in at runtime until 4.7.0; without it, SLF4J
  // falls back to its no-op logger and the server logs nothing.
  runtimeOnly(libs.logback)

  implementation(libs.bundles.ktor.client)
  implementation(libs.bundles.ktor.server)

  implementation(libs.bundles.exposed)

  implementation(libs.prometheus.jvm.metrics)

  runtimeOnly(libs.python.scripting)
  runtimeOnly(libs.kotlin.scripting)
  implementation(libs.java.scripting)

  implementation(libs.hikari)

  runtimeOnly(libs.postgres)
  implementation(libs.socket)

  implementation(libs.commons)
  implementation(libs.flexmark)

  implementation(libs.github)
  // Several of these bring in Jackson, at versions with known vulnerabilities; the BOM raises all of its modules
  implementation(platform(libs.jackson.bom))

  testImplementation(libs.ktor.server.test.host)
  testImplementation(libs.bundles.kotest)

  testImplementation(libs.playwright)

  testImplementation(project(":readingbat-kotest"))
}

val formatter: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")
val releaseDate: String =
  (findProperty("releaseDate") as? String)?.takeIf { it.isNotBlank() } ?: LocalDate.now().format(formatter)
val buildTime: Long = providers.gradleProperty("buildTime").orNull?.toLong() ?: System.currentTimeMillis()

buildConfig {
  packageName("com.readingbat")

  buildConfigField("String", "CORE_NAME", "\"${project.name}\"")
  buildConfigField("String", "CORE_VERSION", "\"${project.version}\"")
  buildConfigField("String", "CORE_RELEASE_DATE", "\"$releaseDate\"")
  buildConfigField("long", "BUILD_TIME", "${buildTime}L")
}

// Exclude top-level entry points from KDocs
extensions.configure<DokkaExtension> {
  dokkaSourceSets.configureEach {
    suppressedFiles.from(
      "src/main/kotlin/Content.kt",
      "src/main/kotlin/TestMain.kt",
    )
  }
}

// Tailwind CSS v4 build via standalone CLI
// Usage: ./gradlew :readingbat-core:tailwindBuild
// The vendored CLI runs only on macOS arm64, so tailwind-css.yml passes the Linux build it downloads as -PtailwindCli.
val tailwindCli = providers.gradleProperty("tailwindCli").getOrElse("./bin/tailwindcss-v4")

tasks.register<Exec>("tailwindBuild") {
  group = "frontend"
  description = "Build Tailwind CSS output from Kotlin source files"
  workingDir = rootProject.projectDir
  commandLine(
    tailwindCli,
    "-i", "readingbat-core/src/main/resources/css/tailwind-input.css",
    "-o", "readingbat-core/src/main/resources/static/tailwind.css",
    "--minify",
  )
}

tasks.register<Exec>("tailwindBuildFull") {
  group = "frontend"
  description = "Build Tailwind CSS output from Kotlin source files (unminified)"
  workingDir = rootProject.projectDir
  commandLine(
    tailwindCli,
    "-i", "readingbat-core/src/main/resources/css/tailwind-input.css",
    "-o", "readingbat-core/src/main/resources/static/tailwind.css",
  )
}

// The tests in com.readingbat.ci read the workflows, dependabot.yml, the Makefile, and scripts/ from the root,
// so a change to them reruns the tests instead of restoring them from the cache.
tasks.test {
  inputs.dir(rootProject.file(".github")).withPropertyName("githubConfig").withPathSensitivity(PathSensitivity.RELATIVE)
  inputs.file(rootProject.file("Makefile")).withPropertyName("makefile").withPathSensitivity(PathSensitivity.NONE)
  inputs.dir(rootProject.file("scripts")).withPropertyName("scripts").withPathSensitivity(PathSensitivity.RELATIVE)
}

// On macOS, regenerate Tailwind CSS before processing resources.
// On Linux (e.g., jitpack.io), the checked-in tailwind.css is used as-is.
val isMac = providers.systemProperty("os.name").map { it.lowercase().contains("mac") }.getOrElse(false)
if (isMac) {
  tasks.named("processResources") {
    dependsOn("tailwindBuild")
  }
}

// Include build uberjars in heroku deploy
tasks.register("stage") {
  dependsOn(tasks.named("build"))
}

