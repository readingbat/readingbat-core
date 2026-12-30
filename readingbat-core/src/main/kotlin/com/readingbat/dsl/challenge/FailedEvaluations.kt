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

package com.readingbat.dsl.challenge

import com.pambrose.common.script.ScriptTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.hours
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Remembers which challenges couldn't be evaluated, and why, so that they aren't tried again at every visit and every
 * check for new content.
 *
 * One that ran out of time is remembered for good. Nothing can stop a script in an endless loop, so running it again
 * would tie up another thread, and a CPU, until the server exits. Any other failure is forgotten after
 * [RETRY_INTERVAL], since its cause may have passed, as when the server was short of memory.
 */
internal class FailedEvaluations(private val timeSource: TimeSource) {
  /** @property retryAt when to try again, or null for never */
  class Failure(val message: String, private val retryAt: TimeMark?) {
    val isCurrent get() = retryAt?.hasPassedNow() != true
  }

  /** Thrown in place of evaluating a challenge that failed before, for the reason in [failure]. */
  class RepeatedFailure(message: String, val failure: Failure) : IllegalStateException(message)

  private val failures = ConcurrentHashMap<String, Failure>()

  /** Returns why what [key] identifies failed, or null if it hasn't or is due for another try. */
  operator fun get(key: String): Failure? = failures[key]?.takeIf { it.isCurrent }

  operator fun contains(key: String) = get(key) != null

  /** Remembers that what [key] identifies failed with [e]. A repeated failure is due when the first one is. */
  fun add(key: String, e: Throwable) {
    failures[key] =
      when (e) {
        is RepeatedFailure -> e.failure
        is ScriptTimeoutException -> Failure(e.message.orEmpty(), retryAt = null)
        else -> Failure(e.message.orEmpty(), timeSource.markNow() + RETRY_INTERVAL)
      }
  }

  companion object {
    val RETRY_INTERVAL = 1.hours
  }
}
