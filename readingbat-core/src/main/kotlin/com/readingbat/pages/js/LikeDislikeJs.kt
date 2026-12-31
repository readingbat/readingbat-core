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

import com.readingbat.common.Constants.LIKE_DESC
import com.readingbat.common.Constants.LIKE_DISLIKE_FUNC
import com.readingbat.common.Constants.SESSION_ID
import com.readingbat.common.Endpoints.LIKE_DISLIKE_ENDPOINT
import com.readingbat.common.ParameterIds.DISLIKE_CLEAR
import com.readingbat.common.ParameterIds.DISLIKE_COLOR
import com.readingbat.common.ParameterIds.LIKE_CLEAR
import com.readingbat.common.ParameterIds.LIKE_COLOR
import com.readingbat.common.ParameterIds.LIKE_SPINNER_ID
import com.readingbat.common.ParameterIds.LIKE_STATUS_ID
import com.readingbat.pages.PageUtils.challengeData
import com.readingbat.pages.PageUtils.rawHtml
import com.readingbat.server.ChallengeName
import com.readingbat.server.GroupName
import com.readingbat.server.LanguageName
import kotlinx.html.SCRIPT
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * Generates the client-side JavaScript for the like/dislike feature on challenge pages.
 *
 * The script posts the user's like or dislike selection to the server and toggles
 * the appropriate icon visibility based on the response.
 */
internal object LikeDislikeJs {
  private val sessionCounter = AtomicInt(0)

  /** Emits the JavaScript function that posts a like/dislike action and toggles the button icons. */
  fun SCRIPT.likeDislikeScript(languageName: LanguageName, groupName: GroupName, challengeName: ChallengeName) {
    val names = challengeData(languageName, groupName, challengeName)
    rawHtml(
      """
    // Not the request that checks answers, since sending this one would cancel that
    var likeRequest = new XMLHttpRequest();

    function $LIKE_DISLIKE_FUNC(desc) {
      let data = "$SESSION_ID=${sessionCounter.incrementAndFetch()}&$names";
      data += "&$LIKE_DESC=" + encodeURIComponent(desc);

      likeRequest.onreadystatechange = likeDislikeHandleDone;
      likeRequest.open("POST", '$LIKE_DISLIKE_ENDPOINT', true);
      likeRequest.setRequestHeader("Content-type", "application/x-www-form-urlencoded");
      likeRequest.send(data);
      return 1;
    }

    function likeDislikeHandleDone() {
      if(likeRequest.readyState == 1) {       // starting
        document.getElementById('$LIKE_SPINNER_ID').innerHTML = '<span class="rb-spinner" aria-hidden="true"></span>';
        document.getElementById('$LIKE_STATUS_ID').innerText = 'Setting like/dislike...';
      }
      else if(likeRequest.readyState == 4) {  // done
        document.getElementById('$LIKE_SPINNER_ID').innerText = '';

        let results;
        try {
          results = JSON.parse(likeRequest.responseText);
        }
        catch(err) {
          // An error or login page, or nothing at all if the connection was lost
          console.log(err.message);
          document.getElementById('$LIKE_STATUS_ID').innerText =
            'Your like or dislike could not be saved. Reload the page and try again.';
          return;
        }
        document.getElementById('$LIKE_STATUS_ID').innerText = '';

        if (results == 0) {
          document.getElementById('$LIKE_CLEAR').style.display = "inline";
          document.getElementById('$LIKE_COLOR').style.display = "none";
          document.getElementById('$DISLIKE_CLEAR').style.display = "inline";
          document.getElementById('$DISLIKE_COLOR').style.display = "none";
        }
        else if (results == 1) {
          document.getElementById('$LIKE_CLEAR').style.display = "none";
          document.getElementById('$LIKE_COLOR').style.display = "inline";
          document.getElementById('$DISLIKE_CLEAR').style.display = "inline";
          document.getElementById('$DISLIKE_COLOR').style.display = "none";
        }
        else {
          document.getElementById('$LIKE_CLEAR').style.display = "inline";
          document.getElementById('$LIKE_COLOR').style.display = "none";
          document.getElementById('$DISLIKE_CLEAR').style.display = "none";
          document.getElementById('$DISLIKE_COLOR').style.display = "inline";
        }
      }
    }
  """,
    )
  }
}
