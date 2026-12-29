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

import com.readingbat.common.FormFields.RETURN_PARAM
import com.readingbat.common.TwClasses
import com.readingbat.common.User
import com.readingbat.common.isNotAdminUser
import com.readingbat.common.isNotValidUser
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.pages.HelpAndLogin.helpAndLogin
import com.readingbat.pages.PageUtils.backLink
import com.readingbat.pages.PageUtils.bodyTitle
import com.readingbat.pages.PageUtils.headDefault
import com.readingbat.pages.PageUtils.loadPingdomScript
import com.readingbat.server.ServerUtils.queryParam
import io.ktor.server.routing.RoutingContext
import kotlinx.html.BODY
import kotlinx.html.TABLE
import kotlinx.html.body
import kotlinx.html.br
import kotlinx.html.div
import kotlinx.html.h3
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.p
import kotlinx.html.stream.createHTML
import kotlinx.html.table
import kotlinx.html.td
import kotlinx.html.tr

/**
 * Generates the admin data dashboard page at `/admin`.
 *
 * Shows which commits the content being served was built from, and how much of it has been
 * evaluated. Requires admin privileges.
 */
internal object AdminPage {
  fun RoutingContext.adminDataPage(
    content: ReadingBatContent,
    user: User?,
  ) =
    createHTML()
      .html {
        head { headDefault() }

        body {
          val returnPath = queryParam(RETURN_PARAM, "/")

          helpAndLogin(content, user, returnPath, false)
          bodyTitle()

          when {
            user.isNotValidUser() -> {
              br { +"Must be logged in for this function" }
            }

            user.isNotAdminUser() -> {
              br { +"Must be a system admin for this function" }
            }

            else -> {
              p { this@body.storedContent(content) }
            }
          }

          backLink(returnPath)
          loadPingdomScript()
        }
      }

  private fun BODY.storedContent(content: ReadingBatContent) {
    h3 { +"Content" }
    div(classes = TwClasses.INDENT_1EM) {
      table { contentStatusRows(content) }
    }
  }

  /** Adds a row for each fact about where [content] came from and how much of it has been evaluated. */
  internal fun TABLE.contentStatusRows(content: ReadingBatContent) {
    fun row(name: String, value: String) =
      tr {
        td { +name }
        td { +value }
      }

    row("Challenges:", content.allChallenges.size.toString())
    row("Challenges evaluated:", content.functionInfoMap.size.toString())
    val old = content.allChallenges.filter { it.isOldVersion }
    if (old.isNotEmpty())
      row("Kept in an old version, since the new one fails:", old.joinToString { it.path })
    row("Content built:", content.origin?.built?.toString() ?: "Not stored in the DBMS")
    content.origin?.commits.orEmpty().forEach { row("${it.repo}:", it.sha) }
  }
}
