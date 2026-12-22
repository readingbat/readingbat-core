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

import com.readingbat.common.Endpoints.ADMIN_ENDPOINT
import com.readingbat.common.FormFields.ADMIN_ACTION_PARAM
import com.readingbat.common.FormFields.DELETE_ALL_DATA
import com.readingbat.common.FormFields.RETURN_PARAM
import com.readingbat.common.Message
import com.readingbat.common.Message.Companion.EMPTY_MESSAGE
import com.readingbat.common.TwClasses
import com.readingbat.common.User
import com.readingbat.common.isNotAdminUser
import com.readingbat.common.isNotValidUser
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.pages.HelpAndLogin.helpAndLogin
import com.readingbat.pages.PageUtils.backLink
import com.readingbat.pages.PageUtils.bodyTitle
import com.readingbat.pages.PageUtils.displayMessage
import com.readingbat.pages.PageUtils.headDefault
import com.readingbat.pages.PageUtils.loadPingdomScript
import com.readingbat.server.ReadingBatServer
import com.readingbat.server.ServerUtils.queryParam
import io.ktor.server.routing.RoutingContext
import kotlinx.html.BODY
import kotlinx.html.FormMethod
import kotlinx.html.TABLE
import kotlinx.html.body
import kotlinx.html.br
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h3
import kotlinx.html.head
import kotlinx.html.html
import kotlinx.html.onSubmit
import kotlinx.html.p
import kotlinx.html.span
import kotlinx.html.stream.createHTML
import kotlinx.html.style
import kotlinx.html.submitInput
import kotlinx.html.table
import kotlinx.html.td
import kotlinx.html.tr

/**
 * Generates the admin data dashboard page at `/admin`.
 *
 * Deletes the content stored in the DBMS, and shows which commits the content being
 * served was built from.
 * Requires admin privileges.
 */
internal object AdminPage {
  fun RoutingContext.adminDataPage(
    content: ReadingBatContent,
    user: User?,
    msg: Message = EMPTY_MESSAGE,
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
              if (msg.isAssigned())
                p {
                  span(classes = msg.colorClass) {
                    this@body.displayMessage(msg)
                  }
                }
              p { this@body.deleteData() }
              p { this@body.storedContent(content) }
            }
          }

          backLink(returnPath)
          loadPingdomScript()
        }
      }

  private fun BODY.deleteData() {
    h3 { +"Delete All Data" }
    div(classes = TwClasses.INDENT_1EM) {
      p { +"Permanently delete all data -- this cannot be undone!" }
      form {
        action = ADMIN_ENDPOINT
        method = FormMethod.post
        onSubmit = "return confirm('Are you sure you want to permanently delete all data ?')"
        submitInput {
          name = ADMIN_ACTION_PARAM
          value = DELETE_ALL_DATA
        }
      }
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
    val snapshot = ReadingBatServer.contentLoader?.snapshot
    val challengeCnt = content.languages.flatMap { it.challengeGroups }.sumOf { it.challenges.size }

    fun row(name: String, value: String) =
      tr {
        td { +name }
        td { +value }
      }

    row("Challenges:", challengeCnt.toString())
    row("Challenges evaluated:", content.functionInfoMap.size.toString())
    row("Content built:", snapshot?.built?.toString() ?: "Not stored in the DBMS")
    snapshot?.commits.orEmpty().forEach { row("${it.repo}:", it.sha) }
  }
}
