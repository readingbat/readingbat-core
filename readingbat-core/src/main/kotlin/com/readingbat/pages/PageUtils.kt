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
import com.pambrose.common.util.pluralize
import com.pambrose.common.util.toDoubleQuoted
import com.pambrose.common.util.toRootPath
import com.readingbat.BuildConfig
import com.readingbat.common.ClassCode
import com.readingbat.common.Constants.ADMIN_FUNC
import com.readingbat.common.Constants.CHALLENGE_SRC
import com.readingbat.common.Constants.CORRECT_COLOR
import com.readingbat.common.Constants.GROUP_SRC
import com.readingbat.common.Constants.ICONS
import com.readingbat.common.Constants.INCOMPLETE_COLOR
import com.readingbat.common.Constants.LANG_SRC
import com.readingbat.common.Constants.NO
import com.readingbat.common.Constants.WRONG_COLOR
import com.readingbat.common.Constants.YES
import com.readingbat.common.Endpoints.CHALLENGE_ROOT
import com.readingbat.common.Endpoints.PRIVACY_POLICY_ENDPOINT
import com.readingbat.common.Endpoints.TAILWIND_CSS_ENDPOINT
import com.readingbat.common.Endpoints.TOS_ENDPOINT
import com.readingbat.common.FormFields.RETURN_PARAM
import com.readingbat.common.Message
import com.readingbat.common.Message.Companion.EMPTY_MESSAGE
import com.readingbat.common.Property
import com.readingbat.common.Property.ANALYTICS_ID
import com.readingbat.common.StaticAssets
import com.readingbat.common.TwClasses
import com.readingbat.common.User
import com.readingbat.common.WsProtocol
import com.readingbat.dsl.LanguageType
import com.readingbat.dsl.LanguageType.Companion.languageTypeList
import com.readingbat.dsl.LanguageType.Java
import com.readingbat.dsl.LanguageType.Kotlin
import com.readingbat.dsl.LanguageType.Python
import com.readingbat.dsl.ReadingBatContent
import com.readingbat.dsl.challenge.Challenge
import com.readingbat.dsl.isProduction
import com.readingbat.pages.ClassSummaryPage.LIKE_DISLIKE
import com.readingbat.pages.ClassSummaryPage.STATS
import com.readingbat.pages.HelpAndLogin.helpAndLogin
import com.readingbat.server.ChallengeName
import com.readingbat.server.GroupName
import com.readingbat.server.LanguageName
import io.ktor.http.ContentType.Text.CSS
import io.ktor.http.formUrlEncode
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingHandler
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.BODY
import kotlinx.html.Entities.nbsp
import kotlinx.html.FlowOrInteractiveOrPhrasingContent
import kotlinx.html.FormMethod
import kotlinx.html.HEAD
import kotlinx.html.HTMLTag
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.id
import kotlinx.html.li
import kotlinx.html.link
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.onClick
import kotlinx.html.onSubmit
import kotlinx.html.p
import kotlinx.html.script
import kotlinx.html.span
import kotlinx.html.style
import kotlinx.html.submitInput
import kotlinx.html.title
import kotlinx.html.ul
import kotlinx.html.unsafe
import org.apache.commons.text.StringEscapeUtils.escapeEcmaScript

/**
 * Shared utility functions for server-side HTML page generation using kotlinx.html.
 *
 * Provides common page elements such as the site header, navigation bar, favicon links,
 * Google Analytics integration, back/home links, and various HTML helper extensions.
 */
internal object PageUtils {
  private const val READING_BAT = "ReadingBat"

  /**
   * The verbatim JS that rewrites the page origin to a WebSocket scheme (https->wss, http->ws),
   * leaving the result in a local `wshost` variable. Emitted from one place here instead of being
   * copy-pasted into every page's WebSocket bootstrap script.
   */
  fun wsHostRewriteJs() =
    """
    var wshost = location.origin;
    if (wshost.startsWith('https:'))
      wshost = wshost.replace(/^https:/, 'wss:');
    else
      wshost = wshost.replace(/^http:/, 'ws:');
    """.trimIndent()

  /**
   * The summary-page `onmessage` handler that colors each invocation cell from the WS results and
   * updates the per-challenge stats / like-dislike cells. Shared by [ClassSummaryPage] and
   * [StudentSummaryPage], which differ only in the id-prefix's first field ([prefixField] =
   * [WsProtocol.USER_ID_FIELD] vs [WsProtocol.GROUP_NAME_FIELD]).
   */
  fun summaryOnMessageJs(prefixField: String) =
    """
    ws.onmessage = function (event) {
      console.log(event.data);
      var obj = JSON.parse(event.data)
      var results = obj["${WsProtocol.RESULTS_FIELD}"]
      var i;
      for (i = 0; i < results.length; i++) {
        var prefix = obj["$prefixField"] + '-' + obj["${WsProtocol.CHALLENGE_NAME_FIELD}"]
        var answers = document.getElementById(prefix + '-' + i)
        answers.style.backgroundColor = results[i] == '$YES' ? '$CORRECT_COLOR'
                                                              : (results[i] == '$NO' ? '$WRONG_COLOR'
                                                                                       : '$INCOMPLETE_COLOR');
        document.getElementById(prefix + '$STATS').innerText = obj["${WsProtocol.STATS_FIELD}"];
        document.getElementById(prefix + '$LIKE_DISLIKE').innerHTML = obj["${WsProtocol.LIKE_DISLIKE_FIELD}"];
      }
    };
    """.trimIndent()

  /** Sets up the default HTML head with favicons, Tailwind CSS, page title, and Google Analytics. */
  fun HEAD.headDefault() {
    // Declared explicitly so the answer-feedback glyphs and any non-ASCII challenge content
    // decode correctly even when a proxy strips or rewrites the Content-Type charset.
    meta { attributes["charset"] = "utf-8" }

    // Declares the width this layout was actually designed for, so phones lay out at 1024px and
    // scale, instead of falling back to the legacy 980px guess that clips the 3-column group grid.
    // Deliberately NOT "width=device-width": there is no responsive CSS behind it, so that would
    // trade a zoomed-but-coherent page for horizontal-scroll breakage. No user-scalable limits.
    meta {
      name = "viewport"
      content = "width=1024"
    }

    // From: https://favicon.io/emoji-favicons/glasses/
    // Each href is built separately rather than concatenated onto a shared prefix: the URLs carry a
    // cache-busting query, which has to stay at the end.
    link {
      rel = "apple-touch-icon"
      sizes = "180x180"
      href = StaticAssets.urlOf(ICONS, "apple-touch-icon.png")
    }
    link {
      rel = "icon"
      type = "image/png"
      sizes = "32x32"
      href = StaticAssets.urlOf(ICONS, "favicon-32x32.png")
    }
    link {
      rel = "icon"
      type = "image/png"
      sizes = "16x16"
      href = StaticAssets.urlOf(ICONS, "favicon-16x16.png")
    }
    link {
      rel = "manifest"
      href = StaticAssets.urlOf(ICONS, "site.webmanifest")
    }

    // Tailwind CSS v4 — built by ./gradlew :readingbat-core:tailwindBuild. Always served locally by
    // the explicit route in UserRoutes, never from a configured CDN: it is rebuilt every release and
    // is only ever in sync with the code that emits the class names.
    link {
      rel = "stylesheet"
      href = "$TAILWIND_CSS_ENDPOINT?v=${BuildConfig.CORE_VERSION}"
      type = CSS.toString()
    }

    title(READING_BAT)

    val analyticsId = ANALYTICS_ID.getPropertyOrNull() ?: ""
    if (isProduction() && analyticsId.isNotBlank()) {
      script {
        async = true
        src = "https://www.googletagmanager.com/gtag/js?id=$analyticsId"
      }
      script {
        rawHtml(
          """
          window.dataLayer = window.dataLayer || [];
          function gtag(){dataLayer.push(arguments);}
          gtag('js', new Date());
          gtag('config', '$analyticsId');
          """,
        )
      }
    }

    // loadRecaptchaScript(recaptchaConfig)
  }

  fun HEAD.clickButtonScript(vararg buttonNames: String) {
    buttonNames.forEach { buttonName ->
      script {
        rawHtml(
          """
          function click$buttonName(event) {
            if (event != null && event.keyCode == 13) {
              event.preventDefault();
              document.getElementById('$buttonName').click();
            }
          }
          """.trimIndent(),
        )
      }
    }
  }

  /**
   * Renders the site wordmark as the page's single `h1`.
   *
   * `font-normal` is deliberate: the base layer bolds `h1`–`h4`, but the wordmark is the largest
   * and lightest-feeling element on the page, and that contrast is part of the identity.
   */
  fun BODY.bodyTitle() {
    h1(classes = "mb-0 font-normal") {
      a {
        href = "/"
        span(classes = "text-4xl") {
          +READING_BAT
        }
      }
      span(classes = "pl-1 text-base") {
        +"code reading practice"
      }
    }
  }

  /** Renders the full page header including help/login bar, site title, welcome message, and language tabs. */
  fun BODY.bodyHeader(
    content: ReadingBatContent,
    user: User?,
    languageType: LanguageType,
    loginPath: String,
    displayWelcomeMsg: Boolean,
    activeClassCode: ClassCode,
    msg: Message = EMPTY_MESSAGE,
  ) {
    helpAndLogin(content, user, loginPath, activeClassCode.isEnabled)
    bodyTitle()

    p(classes = "mb-0") { if (displayWelcomeMsg) +"Welcome to ReadingBat." else rawHtml(nbsp.text) }

    p(classes = "mt-2 mb-0") {
      val colorClass = if (msg.isError) "text-rb-wrong-text" else "text-rb-correct-text"
      span(classes = "$colorClass max-w-[800px]") {
        if (msg.isNotBlank) +(msg.toString()) else rawHtml(nbsp.text)
      }
    }

    div(classes = "pt-1.5 clear-both") {
      nav {
        attributes["aria-label"] = "Languages"
        ul {
          languageTypeList
            .filter { content[it].isNotEmpty() }
            .forEach { lang ->
              li(classes = "h2") {
                if (languageType == lang)
                  id = "selected"
                this@bodyHeader.addLink(lang.name, pathOf(CHALLENGE_ROOT, lang.languageName))
              }
            }
        }
      }
    }

    // -mx-2 cancels the body's 8px margin so the rule runs edge to edge under the tabs.
    div(classes = "-mx-2 border-t border-black clear-both") {
    }
  }

  fun BODY.addLink(text: String, url: String, newWindow: Boolean = false) =
    a {
      href = url
      if (newWindow) target = "_blank"
      +text
    }

  /** Links to [challenge]'s group, followed by an arrow, to start a heading that names the challenge. */
  fun BODY.groupLink(challenge: Challenge) {
    addLink(challenge.groupName.value.decode(), pathOf(CHALLENGE_ROOT, challenge.languageName, challenge.groupName))
    span(classes = "px-0.5") { rawHtml("&rarr;") }
  }

  /** Names [challenge] at the top of its page, with links to its group and to the others in it. */
  fun BODY.challengeHeading(challenge: Challenge) {
    h2(classes = "mb-1") {
      this@challengeHeading.groupLink(challenge)
      +challenge.challengeName.value
    }

    span(classes = "pl-5") { this@challengeHeading.nextPrevChance(challenge, true) }
  }

  /** Links to the challenges on either side of [challenge] in its group, and to a random other one. */
  fun BODY.nextPrevChance(challenge: Challenge, includePrev: Boolean) {
    val challenges = challenge.challengeGroup.challenges
    val pos = challenge.challengeGroup.indexOf(challenge.challengeName)

    fun link(label: String, other: Challenge?) {
      if (other == null)
        +label
      else
        addLink(label, pathOf(CHALLENGE_ROOT, other.path))
    }

    if (includePrev) {
      link("prev", challenges.getOrNull(pos - 1))
      rawHtml("${nbsp.text} | ${nbsp.text}")
    }
    link("next", challenges.getOrNull(pos + 1))
    rawHtml("${nbsp.text} | ${nbsp.text}")
    link("chance", challenges.filterIndexed { i, _ -> i != pos }.randomOrNull())
  }

  fun BODY.privacyPolicy(returnPath: String) =
    p(classes = TwClasses.INDENT_1EM) {
      a {
        href = "$PRIVACY_POLICY_ENDPOINT?$RETURN_PARAM=$returnPath"
        +"Privacy Policy"
      }
    }

  fun BODY.tosPolicy(returnPath: String) =
    p(classes = TwClasses.INDENT_1EM) {
      a {
        href = "$TOS_ENDPOINT?$RETURN_PARAM=$returnPath"
        +"Terms Of Service"
      }
    }

  private fun BODY.linkWithIndent(url: String, text: String, marginLeft: String = "1em") {
    if (url.isNotEmpty()) {
      div {
        style = "font-size:120%; margin-left:$marginLeft"
        p {
          a {
            href = url
            rawHtml("⬅ $text")
          }
        }
      }
    }
  }

  fun enrolleesDesc(enrollees: List<User>): String {
    val studentCount = if (enrollees.isEmpty()) "No" else enrollees.count().toString()
    return " - $studentCount ${"student".pluralize(enrollees.count())} enrolled"
  }

  @Suppress("unused")
  fun BODY.confirmingButton(text: String, endpoint: String, msg: String) {
    form(classes = "m-0") {
      action = endpoint
      method = FormMethod.get
      onSubmit = confirmJs(msg)
      submitInput(classes = "align-middle mt-px mb-0") {
        value = text
      }
    }
  }

  fun BODY.adminButton(text: String, endpoint: String, confirm: String) {
    button(classes = TwClasses.ADMIN_BUTTON) {
      onClick = "$ADMIN_FUNC(${confirm.toDoubleQuoted()}, ${endpoint.toDoubleQuoted()})"
      +text
    }
  }

  fun BODY.displayMessage(msg: Message) = if (msg.isNotBlank) +(msg.toString()) else rawHtml(nbsp.text)

  private val rootVals = ["", "/", Java.contentRoot, Python.contentRoot, Kotlin.contentRoot]

  fun BODY.backLink(vararg pathElems: String = arrayOf("/")) {
    if (pathElems.size == 1 && pathElems[0] in rootVals)
      linkWithIndent(pathElems.toList().toRootPath(), "Home")
    else
      linkWithIndent(pathElems.toList().toRootPath(), "Back")
  }

  fun BODY.loadPingdomScript() {
//    Property.PINGDOM_URL.getPropertyOrNull()?.also {
//      if (it.isNotBlank())
//        script {
//          src = it
//          async = true
//        }
//    }
  }

  fun BODY.loadStatusPageDisplay() {
    Property.STATUS_PAGE_URL.getPropertyOrNull()?.also { if (it.isNotBlank()) script { src = it } }
  }

  fun HTMLTag.rawHtml(html: String) = unsafe { raw(html) }

  @Suppress("unused")
  fun Route.getAndPost(path: String, body: RoutingHandler) {
    get(path, body)
    post(path, body)
  }

  private fun hideShowJs(formName: String, fieldName: String) =
    """
      var pw=document.$formName.$fieldName.type=="password";
      document.$formName.$fieldName.type=pw?"text":"password";
      return false;
    """.trimIndent()

  fun FlowOrInteractiveOrPhrasingContent.hideShowButton(formName: String, fieldName: String, sizePct: Int = 85) {
    button {
      style = "font-size:$sizePct%"
      onClick = hideShowJs(formName, fieldName)
      +"show/hide"
    }
  }

  /** Returns the script for a path of these elements. */
  fun encodeUriElems(vararg elems: Any) =
    elems.joinToString("+'/'+") { "encodeURIComponent('${escapeEcmaScript(it.toString())}')" }

  /** Returns the form data that names a challenge. It is encoded, so it can go inside a string in a script. */
  fun challengeData(languageName: LanguageName, groupName: GroupName, challengeName: ChallengeName) =
    [LANG_SRC to languageName.value, GROUP_SRC to groupName.value, CHALLENGE_SRC to challengeName.value]
      .formUrlEncode()

  /**
   * Returns an `onSubmit` handler that asks [question] and doesn't send the form unless the answer is yes. The question
   * can hold names that users chose, so it is escaped: a quote in one would otherwise end the string, which at best
   * stops the browser from asking, and at worst runs what follows as script.
   */
  fun confirmJs(question: String) = "return confirm('${escapeEcmaScript(question)}')"
}
