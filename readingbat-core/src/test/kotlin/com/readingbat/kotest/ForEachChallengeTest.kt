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

package com.readingbat.kotest

import com.readingbat.TestData
import com.readingbat.kotest.TestSupport.forEachChallenge
import com.readingbat.kotest.TestSupport.pythonGroup
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe

/**
 * forEachChallenge reports failures through Kotest's forAll, which keeps only each exception's
 * message. A content repo's CI then shows that a challenge failed but not where the exception came
 * from, which is how #127's ScriptException went undiagnosed. These guard that the exceptions
 * themselves reach the report.
 */
class ForEachChallengeTest : StringSpec() {
  private val group = TestData.readTestContent().pythonGroup(TestData.GROUP_NAME)

  // Every exception reachable from a thrown error, through causes and suppressed exceptions
  private fun Throwable.reachable(): List<Throwable> =
    generateSequence(this) { it.cause }
      .flatMap { sequenceOf(it) + it.suppressed.flatMap { s -> s.reachable() } }
      .toList()

  init {
    "a failed challenge's exception reaches the report" {
      val failure = IllegalStateException("int_array_test failed")

      val error =
        shouldThrow<AssertionError> {
          group.forEachChallenge { if (challengeName.value == "int_array_test") throw failure }
        }

      error.reachable().filter { it === failure }.size shouldBe 1
    }

    "every failed challenge's exception reaches the report" {
      val failures =
        mapOf(
          "int_array_test" to IllegalStateException("int_array_test failed"),
          "float_test" to IllegalArgumentException("float_test failed"),
        )

      val error =
        shouldThrow<AssertionError> {
          group.forEachChallenge { failures[challengeName.value]?.let { throw it } }
        }

      error.reachable().filter { it in failures.values } shouldContainExactlyInAnyOrder failures.values
    }

    "every challenge runs and nothing is thrown when none fails" {
      val visited: MutableList<String> = []

      group.forEachChallenge { visited += challengeName.value }

      visited shouldContainExactlyInAnyOrder
        listOf("boolean_array_test", "int_array_test", "float_test", "float_array_test", "string_array_test")
    }
  }
}
