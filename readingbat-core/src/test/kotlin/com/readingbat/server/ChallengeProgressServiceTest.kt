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

package com.readingbat.server

import com.pambrose.common.email.Email
import com.pambrose.common.exposed.upsert
import com.readingbat.common.OAuthProvider
import com.readingbat.common.User
import com.readingbat.common.nowInstant
import com.readingbat.withTestApp
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

class ChallengeProgressServiceTest : StringSpec() {
  private fun createUser(name: String): User {
    val tag = System.nanoTime()
    return User.createOAuthUser(FullName(name), Email("$name-$tag@test.com"), OAuthProvider.GITHUB, "gh-$tag")
  }

  private fun User.record(challengeMd5: String, isCorrect: Boolean) =
    transaction {
      with(UserChallengeInfoTable) {
        upsert(conflictIndex = userChallengeInfoIndex) { row ->
          row[userRef] = userDbmsId
          row[md5] = challengeMd5
          row[created] = nowInstant()
          row[updated] = nowInstant()
          row[allCorrect] = isCorrect
          row[likeDislike] = 0
          row[answersJson] = "{}"
        }
      }
    }

  init {
    "no challenges are completed when user is null" {
      withTestApp {
        ChallengeProgressService.completedChallenges(null).shouldBeEmpty()
      }
    }

    "a new user has completed no challenges" {
      withTestApp {
        ChallengeProgressService.completedChallenges(createUser("new")).shouldBeEmpty()
      }
    }

    "only the user's own fully correct challenges are completed" {
      withTestApp {
        val user = createUser("student")
        user.record("correct-1", isCorrect = true)
        user.record("correct-2", isCorrect = true)
        user.record("incorrect", isCorrect = false)
        createUser("other").record("others", isCorrect = true)

        ChallengeProgressService.completedChallenges(user) shouldContainExactlyInAnyOrder ["correct-1", "correct-2"]
      }
    }

    "a challenge answered wrongly after being completed is no longer completed" {
      withTestApp {
        val user = createUser("student")
        user.record("changed", isCorrect = true)
        user.record("changed", isCorrect = false)

        ChallengeProgressService.completedChallenges(user).shouldBeEmpty()
      }
    }
  }
}
