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

package com.readingbat.ci

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * Checks that `tailwind-css.yml` regenerates the stylesheet with the version of Tailwind that built the checked-in one,
 * and that the stylesheet's input tells Tailwind to look for class names in the Kotlin sources alone. Whether the
 * stylesheet matches its input is for the workflow to check.
 */
class TailwindWorkflowTest : StringSpec() {
  init {
    "the Tailwind CSS check should download the version of the vendored CLI" {
      val banner = File("src/main/resources/static/tailwind.css").useLines { it.first() }
      val version = banner.substringAfter("tailwindcss v").substringBefore(" ")
      withClue("bin/tailwindcss-v4 changed: update TAILWIND_VERSION and TAILWIND_SHA256 in tailwind-css.yml") {
        File("../.github/workflows/tailwind-css.yml").readText() shouldContain "TAILWIND_VERSION: \"$version\""
      }
    }

    "the stylesheet should be built from the Kotlin sources alone" {
      val input = File("src/main/resources/css/tailwind-input.css").readText()
      withClue("Without source(none), or with another of these, Tailwind also takes class names from other files") {
        SCANNING_DIRECTIVE.findAll(input).map { it.value }.toList() shouldBe
          ["""@import "tailwindcss" source(none);""", """@source "../../kotlin/**/*.kt";"""]
      }
    }
  }

  companion object {
    // The directives that can name files to search, wherever they are on a line, or bring in a file that does
    private val SCANNING_DIRECTIVE = Regex("""@(import|source|tailwind|config|plugin|reference)\b[^;]*;""")
  }
}
