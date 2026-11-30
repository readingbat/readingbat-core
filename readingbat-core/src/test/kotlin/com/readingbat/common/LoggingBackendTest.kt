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

package com.readingbat.common

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.slf4j.LoggerFactory

/**
 * Logback is ReadingBat's SLF4J backend, and no code names it, so losing it fails nothing: SLF4J
 * falls back to its no-op logger and the server runs without logging. That is what prometheus-proxy
 * 4.7.0 did when it stopped bringing logback in. The class is compared by name because logback is a
 * `runtimeOnly` dependency, off the compile classpath.
 */
class LoggingBackendTest : StringSpec() {
  init {
    "SLF4J should be backed by logback, not the no-op logger" {
      LoggerFactory.getILoggerFactory().javaClass.name shouldBe "ch.qos.logback.classic.LoggerContext"
    }
  }
}
