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

package com.readingbat.playwright

import com.readingbat.TestData.GROUP_NAME
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe

/**
 * Verifies that the answer inputs on a challenge page are edged in the Field Border token,
 * `#767676`, which holds 4.5:1 on white.
 *
 * A Tailwind utility outranks the base layer that gives text fields that border, so a gray utility
 * on the inputs' classes silently replaces it. `border-gray-400` did, and drew the answer box's edge
 * at 2.6:1, under the 3:1 that WCAG asks of a control's boundary. The check reads the computed
 * color of every side of every answer input, so any utility that changes one of them fails it.
 */
class PlaywrightAnswerInputTest : LocalBrowserSpec() {
  init {
    "Answer inputs are edged in the Field Border color" {
      withPage("/content/java/$GROUP_NAME/StringArrayTest1") { page ->
        page.locator(ANSWER_INPUTS).count() shouldBeGreaterThan 0
        page.evaluate(BORDER_COLORS) shouldBe listOf(FIELD_BORDER)
      }
    }
  }

  private companion object {
    const val ANSWER_INPUTS = "input[id^='response']"

    // #767676, the Field Border token
    const val FIELD_BORDER = "rgb(118, 118, 118)"

    // The distinct computed colors of every side of every answer input
    const val BORDER_COLORS =
      """() => [...new Set([...document.querySelectorAll("$ANSWER_INPUTS")].flatMap(e => {
        const s = getComputedStyle(e)
        return [s.borderTopColor, s.borderRightColor, s.borderBottomColor, s.borderLeftColor]
      }))]"""
  }
}
