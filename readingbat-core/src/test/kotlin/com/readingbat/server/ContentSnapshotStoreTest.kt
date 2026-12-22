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

import com.readingbat.dsl.GitHubTestContent
import com.readingbat.dsl.toSnapshot
import com.readingbat.kotest.TestDatabase
import com.readingbat.kotest.TestSupport.initTestProperties
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.TransactionManager
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

/** Tests that stored content comes back unchanged, and that content which can't be read never stops a server. */
class ContentSnapshotStoreTest : StringSpec() {
  private fun snapshot(coreVersion: String = "1.0") =
    GitHubTestContent.create().toSnapshot(coreVersion, "hash").shouldNotBeNull()

  private fun newStore(site: String = "site-${System.nanoTime()}") = site to DbmsSnapshotStore(site)

  private fun corrupt(site: String, version: Int? = null, json: String? = null) =
    transaction {
      ContentSnapshotsTable.update({ ContentSnapshotsTable.siteKey eq site }) { row ->
        version?.let { row[formatVersion] = it }
        json?.let { row[snapshotJson] = it }
      }
    }

  init {
    beforeSpec {
      initTestProperties()
      TestDatabase.connectAndMigrate()
    }

    "a saved snapshot is loaded as it was, by its own site only" {
      val (_, store) = newStore()
      val (_, other) = newStore()
      store.load().shouldBeNull()
      val saved = snapshot().also { store.save(it) }
      store.load() shouldBe saved
      other.load().shouldBeNull()
    }

    "a second save replaces the first" {
      val (site, store) = newStore()
      store.save(snapshot("1.0"))
      store.save(snapshot("2.0"))
      store.load()?.coreVersion shouldBe "2.0"
      val rows =
        transaction { ContentSnapshotsTable.selectAll().where { ContentSnapshotsTable.siteKey eq site }.count() }
      rows shouldBe 1
    }

    "delete reports whether there was anything to delete" {
      val (_, store) = newStore()
      store.delete() shouldBe false
      store.save(snapshot())
      store.delete() shouldBe true
      store.load().shouldBeNull()
    }

    "a snapshot in another format, or that can't be parsed, is ignored" {
      val (site, store) = newStore()
      store.save(snapshot())
      corrupt(site, version = 999)
      store.load().shouldBeNull()

      store.save(snapshot())
      corrupt(site, json = "{")
      store.load().shouldBeNull()

      val saved = snapshot().also { store.save(it) }
      store.load() shouldBe saved
    }

    "a missing table is survived, since a new version may start before its migration has run" {
      val (_, store) = newStore()

      fun rename(from: String, to: String) =
        transaction { TransactionManager.current().exec("ALTER TABLE $from RENAME TO $to") }
      rename("content_snapshots", "content_snapshots_gone")
      try {
        store.load().shouldBeNull()
        store.save(snapshot())
        store.delete() shouldBe false
      } finally {
        rename("content_snapshots_gone", "content_snapshots")
      }
    }
  }
}
