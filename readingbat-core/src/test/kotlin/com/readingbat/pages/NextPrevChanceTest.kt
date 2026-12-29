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

package com.readingbat.pages

import com.readingbat.dsl.ReturnType.FloatType
import com.readingbat.dsl.readingBatContent
import com.readingbat.pages.PageUtils.nextPrevChance
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.html.body
import kotlinx.html.html
import kotlinx.html.stream.createHTML

/** Tests the links from a challenge to the others in its group. */
class NextPrevChanceTest : StringSpec() {
  private val content =
    readingBatContent {
      python {
        for (size in [1, 3]) {
          group("Group of $size") {
            packageName = "testcontent"
            repeat(size) { i -> challenge("challenge_$i") { returnType = FloatType } }
          }
        }
      }
    }

  private fun html(size: Int, pos: Int) =
    createHTML().html { body { nextPrevChance(content.python["Group of $size"].challenges[pos], true) } }

  /** The number of the challenge that each link leads to, by its label. */
  private fun links(size: Int, pos: Int) =
    Regex("""<a href="/content/python/Group of $size/challenge_(\d)">(\w+)</a>""")
      .findAll(html(size, pos))
      .associate { it.groupValues[2] to it.groupValues[1].toInt() }

  init {
    "prev and next lead to the challenges on either side, if there are any" {
      links(3, 0) - "chance" shouldBe mapOf("next" to 1)
      links(3, 1) - "chance" shouldBe mapOf("prev" to 0, "next" to 2)
      links(3, 2) - "chance" shouldBe mapOf("prev" to 1)
    }

    "chance leads to any challenge but this one" {
      List(100) { links(3, 1)["chance"] }.toSet() shouldBe setOf(0, 2)
    }

    "the only challenge in a group has the labels without links" {
      links(1, 0) shouldBe emptyMap()
      for (label in ["prev", "next", "chance"]) {
        html(1, 0) shouldContain label
      }
    }
  }
}
