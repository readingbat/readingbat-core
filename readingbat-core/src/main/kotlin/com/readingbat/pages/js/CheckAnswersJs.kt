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

package com.readingbat.pages.js

import com.readingbat.common.Constants.CHALLENGE_SRC
import com.readingbat.common.Constants.CORRECT_COLOR
import com.readingbat.common.Constants.GROUP_SRC
import com.readingbat.common.Constants.LANG_SRC
import com.readingbat.common.Constants.NO_ANSWER_COLOR
import com.readingbat.common.Constants.PROCESS_USER_ANSWERS_FUNC
import com.readingbat.common.Constants.RESP
import com.readingbat.common.Constants.SESSION_ID
import com.readingbat.common.Constants.WRONG_COLOR
import com.readingbat.common.Endpoints.CHECK_ANSWERS_ENDPOINT
import com.readingbat.common.ParameterIds.FEEDBACK_ID
import com.readingbat.common.ParameterIds.HINT_ID
import com.readingbat.common.ParameterIds.NEXTPREVCHANCE_ID
import com.readingbat.common.ParameterIds.SPINNER_ID
import com.readingbat.common.ParameterIds.STATUS_ID
import com.readingbat.common.ParameterIds.SUCCESS_ID
import com.readingbat.pages.PageUtils.rawHtml
import com.readingbat.posts.AnswerStatus.CORRECT
import com.readingbat.posts.AnswerStatus.NOT_ANSWERED
import com.readingbat.server.ChallengeName
import com.readingbat.server.GroupName
import com.readingbat.server.LanguageName
import kotlinx.html.SCRIPT
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Generates the client-side JavaScript for submitting and checking challenge answers.
 *
 * The script posts user responses to the server via XMLHttpRequest and updates the UI
 * with per-answer feedback (correct, incorrect, not answered) and optional hints.
 *
 * Feedback is never carried by color alone: each cell is filled with its status color *and*
 * labeled with a "✓ correct" / "✗ try again" glyph, and the outcome count is written into the
 * `role="status"` live region so it is announced to assistive technology.
 */
internal object CheckAnswersJs {
  private val sessionCounter = AtomicInt(0)

  /** Emits the JavaScript function that posts user answers and processes the server's correctness response. */
  fun SCRIPT.checkAnswersScript(languageName: LanguageName, groupName: GroupName, challengeName: ChallengeName) =
    rawHtml(
      """
    var re = new XMLHttpRequest();

    function $PROCESS_USER_ANSWERS_FUNC(event, cnt) {
      // event will equal null on button press
      if (event != null && (event.keyCode != 13 && event.keyCode != 9))
        return 1;

      let data = "$SESSION_ID=${sessionCounter.incrementAndFetch()}&$LANG_SRC=$languageName&$GROUP_SRC=$groupName&$CHALLENGE_SRC=$challengeName";
      try {
        for (let i = 0; i < cnt; i++) {
          let x = document.getElementById("$FEEDBACK_ID"+i);
          x.style.backgroundColor = "white";
          x.innerText = '';

          document.getElementById("$HINT_ID"+i).innerText = '';

          let ur = document.getElementById("$RESP"+i).value;
          data += "&$RESP" + i + "=" + encodeURIComponent(ur);
        }
      }
      catch(err) {
        console.log(err.message);
        return 0;
      }

      re.onreadystatechange = checkAnswerHandleDone;
      re.open("POST", '$CHECK_ANSWERS_ENDPOINT', true);
      re.setRequestHeader("Content-type", "application/x-www-form-urlencoded");
      re.send(data);
      return 1;
    }

    function checkAnswerHandleDone(){
      if(re.readyState == 1) {  // starting
        document.getElementById('$SPINNER_ID').innerHTML = '<span class="rb-spinner" aria-hidden="true"></span>';
        document.getElementById('$STATUS_ID').innerText = 'Checking answers...';
        document.getElementById('$SUCCESS_ID').innerText = '';
        document.getElementById('$NEXTPREVCHANCE_ID').style.display = "none";
      }
      else if(re.readyState == 4) {  // done
        document.getElementById('$SPINNER_ID').innerText = '';

        let results;
        try {
          results = JSON.parse(re.responseText);
        }
        catch(err) {
          // An error or login page, or nothing at all if the connection was lost
          console.log(err.message);
          document.getElementById('$STATUS_ID').innerText =
            'Your answers could not be checked. Reload the page and try again.';
          return;
        }

        let success = true;
        let correctCount = 0;
        for (let i = 0; i < results.length; i++) {
          let x = document.getElementById("$FEEDBACK_ID"+i);
          if (results[i][0] == ${NOT_ANSWERED.value}) {
            x.style.backgroundColor = '$NO_ANSWER_COLOR';
            x.innerText = '';
            success = false;
          }
          else if (results[i][0] == ${CORRECT.value}) {
            x.style.backgroundColor = '$CORRECT_COLOR';
            x.innerText = '✓ correct';
            correctCount++;
          }
          else {
            x.style.backgroundColor = '$WRONG_COLOR';
            x.innerText = '✗ try again';
            success = false;
            document.getElementById("$HINT_ID"+i).innerText = results[i][1];
          }
        }

        document.getElementById('$STATUS_ID').innerText =
          success ? '' : correctCount + " of " + results.length + " correct.";
        document.getElementById('$SUCCESS_ID').innerText = success ? "Success! Congratulations!" : "";
        document.getElementById('$NEXTPREVCHANCE_ID').style.display = success ? "inline" : "none";
      }
    }
  """,
    )
}
