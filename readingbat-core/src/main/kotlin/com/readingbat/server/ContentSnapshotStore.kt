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
import com.pambrose.common.exposed.upsert
import com.readingbat.common.nowInstant
import com.readingbat.dsl.ContentSnapshot
import com.readingbat.server.ContentSnapshotsTable.formatVersion
import com.readingbat.server.ContentSnapshotsTable.siteKey
import com.readingbat.server.ContentSnapshotsTable.snapshotJson
import com.readingbat.server.ContentSnapshotsTable.updated
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/** Keeps the evaluated content of one site between runs of the server. */
internal interface ContentSnapshotStore {
  /** Returns the stored snapshot, or null if there is none that this version of the server can read. */
  fun load(): ContentSnapshot?

  fun save(snapshot: ContentSnapshot)

  /** Deletes the stored snapshot and returns whether there was one. */
  fun delete(): Boolean
}

/**
 * Keeps snapshots in the DBMS, in the row of [ContentSnapshotsTable] for [site].
 *
 * A snapshot only saves the time to build the content again, so a failure here, such as from a table that hasn't been
 * created yet, is logged and never thrown.
 */
internal class DbmsSnapshotStore(private val site: String) : ContentSnapshotStore {
  override fun load(): ContentSnapshot? =
    attempt("read") {
      readonlyTx {
        ContentSnapshotsTable
          .select(formatVersion, snapshotJson)
          .where { siteKey eq site }
          .firstOrNull()
          ?.let { it[formatVersion] to it[snapshotJson] }
      }?.let { (version, json) ->
        if (version == ContentSnapshot.FORMAT_VERSION) {
          Json.decodeFromString<ContentSnapshot>(json)
        } else {
          logger.info { "Ignoring stored content in format $version, not ${ContentSnapshot.FORMAT_VERSION}" }
          null
        }
      }
    }

  override fun save(snapshot: ContentSnapshot) {
    attempt("save") {
      val json = Json.encodeToString(snapshot)
      transaction {
        with(ContentSnapshotsTable) {
          upsert(conflictIndex = contentSnapshotsIndex) { row ->
            row[siteKey] = site
            row[updated] = nowInstant()
            row[formatVersion] = ContentSnapshot.FORMAT_VERSION
            row[snapshotJson] = json
          }
        }
      }
      logger.info { "Saved ${snapshot.challenges.size} challenges to the DBMS (${json.length} chars)" }
    }
  }

  override fun delete(): Boolean =
    attempt("delete") { transaction { ContentSnapshotsTable.deleteWhere { siteKey eq site } } > 0 } ?: false

  private fun <T> attempt(action: String, block: () -> T): T? =
    runCatching(block)
      .onFailure { e -> logger.warn(e) { "Unable to $action the stored content. Has $MIGRATION been applied?" } }
      .getOrNull()

  private companion object {
    private val logger = KotlinLogging.logger {}
    private const val MIGRATION = "V006__create_content_snapshots.sql"
  }
}
