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

import com.pambrose.common.util.decode
import com.pambrose.common.util.pathOf
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.TwClasses
import com.readingbat.common.User
import com.readingbat.common.User.Companion.queryActiveTeachingClassCode
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.pages.PageUtils.addLink
import com.readingbat.pages.PageUtils.backLink
import com.readingbat.pages.PageUtils.bodyHeader
import com.readingbat.pages.PageUtils.headDefault
import com.readingbat.pages.PageUtils.loadPingdomScript
import com.readingbat.pages.PageUtils.rawHtml
import kotlinx.html.body
import kotlinx.html.div
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.stream.createHTML

/**
 * Generates the page shown for a challenge that can't be evaluated and has no old version to show instead.
 */
internal object UnavailableChallengePage {
  fun unavailableChallengePage(content: ReadingBatContent, user: User?, challenge: Challenge): String =
    createHTML()
      .html {
        val languageName = challenge.languageName
        val groupName = challenge.groupName
        val challengeName = challenge.challengeName
        val loginPath = pathOf(CHALLENGE_ROOT, languageName, groupName, challengeName)

        head { headDefault() }

        body {
          bodyHeader(content, user, challenge.languageType, loginPath, false, queryActiveTeachingClassCode(user))

          h2 {
            this@body.addLink(groupName.value.decode(), pathOf(CHALLENGE_ROOT, languageName, groupName))
            span(classes = "px-0.5") { rawHtml("&rarr;") }
            +challengeName.value
          }

          div(classes = TwClasses.INDENT_1EM) {
            p { +"This challenge is unavailable right now. Please try another one, or come back to it later." }
          }

          backLink(CHALLENGE_ROOT, languageName.value, groupName.value)
          loadPingdomScript()
        }
      }
}
