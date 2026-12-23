# Serve content from a DBMS snapshot, rebuilt only when it changes

Design, 2026-12-22.

## Intent

After every deploy, readingbat.com shows the loading page until its content is ready, and each challenge is slow the
first time someone opens it. A restart should serve finished content at once, and content should be rebuilt only when it
has changed.

The production log of the 2026-12-22 deploy (one instance, 1 vCPU, 2 GB) shows where the 92 seconds went:

| Part of the load | Time |
|---|---|
| Compiling 4 Kotlin scripts (the site's `Content.kt` 29 s, java-content 12 s, python-content 9 s, maleich 6 s) | ~56 s |
| 30 GitHub directory listings, about 7 API calls each, one after another | ~36 s |
| Downloading the three remote `Content.kt` files | <0.5 s |

Each of the ~435 challenges is then downloaded and run through a script engine on its first use.

## Goals

- A restart with a stored snapshot needs no script engine and no answer from GitHub before it serves pages.
- No challenge is slow on first use once its answers have been computed.
- A push to a content repo reaches the site without a deploy, within the check interval plus the rebuild.
- Content that is being served keeps being served until its replacement is complete.

## Non-goals

- Webhooks.
- Coordinating several instances. Each would check on its own, and saves are idempotent.
- Changes to readingbat-site or the content repos.

## Anti-goals

- Saving or swapping in content that is missing a repo because GitHub was down or a `Content.kt` didn't compile.
- Running anything read from the DBMS as code. It holds results only.

## Approaches

- **A. Store the raw GitHub files.** Simple, but removes only the listings: every restart still compiles for ~56 s, and
  then has to run every challenge again to avoid slow first use.
- **B. Store the processed content**: groups, challenges, source, and computed answers. A restart restores it into
  memory. More code, for the model and for rebuilding content from it. **Chosen by the maintainer.**
- **C. No DBMS.** Fewer GitHub calls, and all challenges run in the background after each start. Least code, but startup
  stays around a minute and the work repeats on every deploy.

For noticing changes, the maintainer chose a check at startup and every 10 minutes, over checking only at startup and
on an admin reset, and over a webhook. The accepted trade-off is that a push to any content repo, including
`maleich/ReadingBat-content`, runs its code on the server within minutes rather than at the next restart.

## Design

```
start ─ read snapshot ─┬─ found ──► restore ► READY ► check GitHub
                       └─ none ───► run DSL ► READY ► run all challenges in background ► save
every 10 min / admin reset ─ files used, Content.kt, core version all unchanged? ─ yes ► done
                                       └─ no ► run DSL at the new commits ► run only changed challenges ► save + swap
```

- **`RepoReader`** (`dsl/`) has a branch's commit SHA and a commit's files. The GitHub one downloads the commit's
  archive: one API call that returns every file's name and text from the same commit. The approved plan named a tree
  listing plus one raw download per challenge; that is ~435 anonymous requests in a first build, which could be
  rate-limited.
- **`ContentSources`** (`dsl/`) belongs to one `ReadingBatContent` and the contents it includes. It reads each repo at
  one commit, records the includes that failed, which `evalContent` otherwise logs and replaces with empty content, and
  holds the one cache of evaluated challenges that all of them share.
- **`ContentSnapshot`** (`dsl/`) is the serializable model, with conversions both ways. Each evaluated challenge has a
  key made of everything its answers depend on: core version, language, name, path, declared return type, DSL
  description, and source. A matching key reuses the stored answers.
- **`ContentSnapshotStore`** (`server/`) keeps one row per site in `content_snapshots`. A missing table, unreadable
  JSON, or another format version means a full build, never a failed start.
- **`ContentLoader`** (`server/`) owns loading, checking, building, and swapping.

It is on when `contentCachingEnabled` is true, which already requires the DBMS and is set in production. Content with a
local-file group can't be snapshotted, since nothing says when its files change, and behaves as before, except that
production now loads its challenges in the background.

After a core upgrade the old snapshot serves at once while every answer is recomputed.

A new commit only leads to a build if it changes something the content uses. The snapshot lists the files that the build
read in each repo, and the directories it listed, with a hash of them. If the hash is the same at the new commit, the
snapshot just moves to that commit, for the price of one download. In the six months before this, none of the content
repos' 37 commits changed challenge code, and each would have meant about a minute of compiling.

A failed build is retried at the next check if an I/O error caused it, and otherwise hourly, or as soon as something it
used changes, so a `Content.kt` that doesn't compile isn't compiled every 10 minutes. A new commit that can't be
downloaded doesn't start a build. The next check tries it again.

Challenge scripts get a 2-minute limit, so an endless loop in a pushed challenge can't block every later update.

`ContentCaches` goes away: its entries never expire, so they would hide changes, and its directory key left out the
repo.

## Rollout

`make dbmigrate` runs against production before the deploy, as the role the server signs in with. Its Flyway history needs
a baseline of `V005` first, since the migrations before `V006` were applied there by hand. Without the table the server
starts as slowly as before. The first deploy still compiles the scripts and fills the snapshot; later restarts use it.

## Measured

The real site and its 430 challenges, in a container with production's 1 CPU and 2 GB, on a faster CPU than
production's (2026-12-22):

| Start | Content served after | Peak memory |
|---|---|---|
| First, nothing stored | 12 s for the DSL; all answers after 65 s | 2,048 MB, the limit |
| Nothing changed | 2 s | 214 MB |
| One repo changed | 2 s; new content after 10 s more | 583 MB |
| New core version | 2 s; new answers after 57 s more | 1,984 MB |

The peaks near the limit come from the heap, which the site lets grow to 75% of memory, plus about 450 MB outside it.
Nothing was killed, but there is no room to spare. With `-XX:MaxRAMPercentage=60` the core-version start peaked at
1,633 MB and took 59 s instead of 57 s.
