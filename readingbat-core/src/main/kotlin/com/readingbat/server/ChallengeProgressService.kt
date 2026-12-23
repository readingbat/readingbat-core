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

import com.pambrose.common.exposed.readonlyTx
import com.readingbat.common.User
import com.readingbat.dsl.isDbmsEnabled
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.select

/** Service for querying which challenges a user has completed, from the `all_correct` flag in [UserChallengeInfoTable]. */
internal object ChallengeProgressService {
  /**
   * Returns the MD5 hashes of the challenges, in any language, that [user] has answered correctly in full. Empty if the
   * DBMS is disabled or [user] is null.
   *
   * A page asks once and looks up each of its challenges here, since a query for each would make it wait hundreds of
   * times for the DBMS.
   */
  fun completedChallenges(user: User?): Set<String> =
    when {
      !isDbmsEnabled() || user == null -> {
        emptySet()
      }

      else -> {
        readonlyTx {
          with(UserChallengeInfoTable) {
            select(md5)
              .where { (userRef eq user.userDbmsId) and (allCorrect eq true) }
              .map { it[md5] }
              .toSet()
          }
        }
      }
    }
}
