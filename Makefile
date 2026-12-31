.PHONY: default help stop tw-css tw-full-css clean clean-all build scan uberjar uber run tests \
        ci ci-css ci-build ci-docs remote-tests \
        coverage coverage-html coverage-xml coverage-log \
        coverage-verify coverage-open coverage-packages coverage-clean \
        db-start db-stop db-reset _db-up dbinfo dbclean dbmigrate dbvalidate \
        lint detekt detekt-baseline zizmor advisories \
        depends versions versions-all kdocs check-site upgrade-site upgrade-wrapper \
        clean-docs site \
        publish-local publish-local-snapshot publish-snapshot publish-maven-central \
        release release-check release-prs release-tag release-promote release-notes _confirm-release \
        _check-gpg-env _check-maven-central-env _require-version _require-final-version _require-gradle-version

VERSION := $(shell sed -n 's/^version=\(.*\)/\1/p' gradle.properties)
GRADLE_VERSION := $(shell sed -n 's/^gradle-wrapper = "\(.*\)"/\1/p' gradle/libs.versions.toml)

WEBSITE_DIR := website
SITE_DIR := $(WEBSITE_DIR)/readingbat-core

# `make release` publishes only from a clean, up-to-date checkout of this branch whose GitHub CI has passed: develop,
# where pull requests go, or master for a hotfix (RELEASE_BRANCH=master; see Hotfixes in AGENTS.md).
RELEASE_BRANCH ?= develop
# The default branch, which holds the last release and which the docs site deploys from. `make release` fast-forwards it
# to the release (release-promote), and nothing else moves it but a hotfix/ branch's pull request.
RELEASED_BRANCH := master
# The branches pull requests merge into: develop, and master for a hotfix/ branch's. release-prs accepts a pull request
# merged into either, whichever branch a release is cut from, since a release's history holds both kinds.
MERGE_BRANCHES := develop master
# The artifacts every publish releases to Maven Central, as $(MAVEN_GROUP):<artifact>, at one version: the subprojects
# that configurePublishing() in build.gradle.kts applies the publishing plugin to. release-check and the release's
# confirmation read them from here.
MAVEN_GROUP := $(shell sed -n 's/^group=\(.*\)/\1/p' gradle.properties)
MAVEN_ARTIFACTS := readingbat-core readingbat-kotest
MAVEN_CENTRAL_URL := https://repo1.maven.org/maven2/$(subst .,/,$(MAVEN_GROUP))
# VERSION with its dots escaped, for the extended regexes that find VERSION's release notes headings
VERSION_RE := $(subst .,\.,$(VERSION))
# The release notes every release adds a VERSION section to. CHANGELOG.md heads it '## [VERSION] - YYYY-MM-DD' and
# the other two '## vVERSION — YYYY-MM-DD'; each ends it with a compare/PREVIOUS...VERSION link, the full changelog.
RELEASE_NOTES_FILES := CHANGELOG.md RELEASE_NOTES.md $(SITE_DIR)/docs/release-notes.md
# The CI jobs that must have passed for the release commit, as workflow-file/job-name, separated by semicolons since
# job names can hold spaces. make release itself runs only the build and tests (ci-build), so these are what cover the
# Linux test run, with its WebKit browser tests, the Tailwind CSS freshness check, and the workflow audit. docs.yml's
# build is here because the docs site, release notes included, must build from the release commit: release-promote's
# push to master then deploys it, and docs.yml's deploy job runs on master alone, so it is skipped on develop. CodeQL's
# default setup has no workflow file, so its analyses count only among the checks that must all pass. Renaming one of
# these jobs, or adding a check a release should wait for, means updating this list.
RELEASE_REQUIRED_JOBS := test.yml/test;tailwind-css.yml/Generated CSS matches its source;\
	zizmor.yml/Audit GitHub Actions workflows;docs.yml/build
# git's settings for checking a signature against gpg.ssh.allowedSignersFile with ssh-keygen alone, whatever
# gpg.ssh.program signs with: release-tag checks the tag it makes, and release-promote the tag it promotes.
VERIFY_SSH := -c gpg.ssh.program=ssh-keygen -c gpg.program=false -c gpg.openpgp.program=false -c gpg.x509.program=false
# HEAD when make started. `release` passes it on to `_confirm-release`, which publishes nothing if HEAD has moved
# since release-check vetted it, so the pull requests it lists are the ones published.
RELEASE_SHA := $(shell git rev-parse HEAD 2>/dev/null)
# The pull requests a release takes whatever their commits are, by number, such as a contributor's once you have read
# it, or one merged before you signed your commits. Give them on the command line, never in a file a pull request can
# change: make release RELEASE_ACCEPT_PRS="159 160". See Signed commits in AGENTS.md.
RELEASE_ACCEPT_PRS ?=

GPG_ENV = \
	ORG_GRADLE_PROJECT_signingInMemoryKey="$$(gpg --armor --export-secret-keys "$$GPG_SIGNING_KEY_ID")" \
	ORG_GRADLE_PROJECT_signingInMemoryKeyId="$$GPG_SIGNING_KEY_ID" \
	ORG_GRADLE_PROJECT_signingInMemoryKeyPassword="$$(security find-generic-password -a "gpg-signing" -s "gradle-signing-password" -w)"

# Maven Central's credentials, a user token's name and password from central.sonatype.com, from the macOS keychain, as
# the signing key's passphrase is: the maven-central-username and maven-central-password entries (account
# maven-central), shared by every repository that publishes this way. They reach only the publishing commands, as the
# vanniktech plugin's mavenCentralUsername and mavenCentralPassword, never ~/.gradle/gradle.properties, which every
# Gradle build on the machine is given. Add them once with
#   security add-generic-password -a maven-central -s maven-central-username -U -w
#   security add-generic-password -a maven-central -s maven-central-password -U -w
# each of which asks for the value, so it stays out of the shell's history.
MAVEN_CENTRAL_ENV = \
	ORG_GRADLE_PROJECT_mavenCentralUsername="$$(security find-generic-password -a "maven-central" -s "maven-central-username" -w)" \
	ORG_GRADLE_PROJECT_mavenCentralPassword="$$(security find-generic-password -a "maven-central" -s "maven-central-password" -w)"

default: help

help:  ## Show this help (list of targets)
	@awk 'BEGIN {FS = ":.*?## "; printf "Usage: make <target>\n\nTargets:\n"} \
		/^[a-zA-Z0-9_-]+:.*?## / {printf "  \033[36m%-22s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)

stop: ## Stop the Gradle daemon
	./gradlew --stop

tw-css: ## Build Tailwind CSS (incremental)
	./gradlew :readingbat-core:tailwindBuild

tw-full-css: ## Build Tailwind CSS (full)
	./gradlew :readingbat-core:tailwindBuildFull

clean: ## Clean build outputs
	./gradlew clean

clean-all: clean clean-docs ## Clean build outputs, .gradle caches, and docs
	rm -rf .gradle readingbat-core/.gradle readingbat-kotest/.gradle

build: tw-css ## Build the project (skips tests)
	./gradlew build -x test

scan: ## Build with a Gradle build scan (skips tests)
	./gradlew build --scan -x test

uberjar: ## Build the executable uberjar
	./gradlew uberjar

uber: uberjar ## Build and run the uberjar
	java -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=build -jar build/libs/server.jar

run: ## Run the application
	./gradlew run

tests: ## Run all tests
	./gradlew check

# ci runs what the GitHub workflows run, in the order a failure would surface; `make -k ci` keeps going past a
# failure. Not reproducible locally: the Codecov upload, the Pages deploy, and the checks GitHub runs as apps or
# repository settings (CodeQL default setup, Codacy, GitGuardian).
ci: ci-css ci-build zizmor ci-docs ## Run the GitHub CI checks locally: CSS freshness, build and tests, zizmor, docs

# Like tailwind-css.yml, this compares the regenerated stylesheet with git, so one that is regenerated but not yet
# staged or committed fails. bin/tailwindcss-v4 is a macOS arm64 binary; that workflow downloads the Linux build.
ci-css: ## Fail if the checked-in Tailwind CSS is stale (tailwind-css.yml)
	@if [ "$$(uname -s)-$$(uname -m)" != "Darwin-arm64" ]; then \
		echo "Skipping the Tailwind CSS check: bin/tailwindcss-v4 runs only on macOS arm64"; exit 0; \
	fi; \
	./gradlew :readingbat-core:tailwindBuild || exit 1; \
	css=readingbat-core/src/main/resources/static/tailwind.css; \
	if git diff --quiet -- "$$css"; then echo "$$css is up to date with its source."; \
	else echo "ERROR: $$css is out of date. Commit the regenerated file." >&2; git diff --stat -- "$$css"; exit 1; fi

# On Linux, the WebKit tests also need the OS libraries test.yml installs with `npx playwright install-deps webkit`.
ci-build: ## Build, lint, test, and write the coverage XML (test.yml)
	./gradlew build koverXmlReport

# docs.yml builds the site on pushes to develop and master and deploys it from master alone, so a broken site build
# otherwise surfaces only after the merge.
ci-docs: ## Build the KDocs and the docs site without deploying (docs.yml)
	./gradlew dokkaGenerateHtml
	(cd $(SITE_DIR) && uv run zensical build --clean)
	cp -r readingbat-core/build/dokka/html/* $(SITE_DIR)/site/kdocs/

coverage: coverage-html coverage-xml ## Generate HTML and XML coverage reports

coverage-html: ## Generate HTML coverage report
	./gradlew koverHtmlReport

coverage-xml: ## Generate XML coverage report
	./gradlew koverXmlReport

coverage-log: ## Print coverage summary to log
	./gradlew koverLog

coverage-verify: ## Verify coverage threshold
	./gradlew koverVerify

coverage-open: coverage-html ## Open the HTML coverage report in a browser
	open build/reports/kover/html/index.html

coverage-packages: coverage-xml ## Print per-package coverage breakdown
	@python3 scripts/coverage_packages.py

coverage-clean: ## Remove coverage reports and test results
	./gradlew cleanTest
	rm -rf build/reports/kover build/kover

remote-tests: ## Run Playwright endpoint tests against readingbat.com
	TEST_BASE_URL=https://readingbat.com ./gradlew :readingbat-core:test --tests "PlaywrightEndpointTest"

# The local PostgreSQL instance, for make run and the Flyway targets below: their defaults name this port, user and
# database, and the Flyway targets' this password, which make run needs as DBMS_PASSWORD. Override any of these, e.g.
# `make db-start DB_PORT=5434`, and set DBMS_URL to match. The image is the release production runs. Published on
# localhost only, since the password is in this file. The data directory names the release because no other can open its
# files: an older setup can have PostgreSQL 17's in ~/docker/volumes/readingbat.
DB_CONTAINER ?= readingbat
DB_IMAGE     ?= postgres:18
DB_USER      ?= postgres
DB_PASSWORD  ?= docker
DB_NAME      ?= readingbat
DB_PORT      ?= 5432
DB_DATA_DIR  ?= $(HOME)/docker/volumes/$(DB_CONTAINER)-18

# Only a -D on Gradle's command line wins over everything else that can name Flyway's database: DBMS_URL in
# secrets/secrets.env or the shell, which can be production's, FLYWAY_URL, and flyway.url as a Gradle or JVM property.
# With -P, FLYWAY_URL won.
db-start: _db-up ## Start the local PostgreSQL instance, create the readingbat database if it is missing, and migrate it
	@if ! docker exec $(DB_CONTAINER) psql -U $(DB_USER) -tAc \
			"SELECT 1 FROM pg_database WHERE datname = '$(DB_NAME)'" | grep -qx 1; then \
		docker exec $(DB_CONTAINER) createdb -U $(DB_USER) $(DB_NAME) || exit 1; \
		echo "Created $(DB_NAME)"; \
	fi
	@./gradlew -q flywayMigrate -Dflyway.url=jdbc:postgresql://localhost:$(DB_PORT)/$(DB_NAME) \
		-Dflyway.user=$(DB_USER) -Dflyway.password=$(DB_PASSWORD)
	@echo "Postgres ready: jdbc:postgresql://localhost:$(DB_PORT)/$(DB_NAME) (user $(DB_USER), password $(DB_PASSWORD))"

db-reset: _db-up ## Drop the local readingbat database and create it again, migrated (its data is lost)
	@docker exec $(DB_CONTAINER) dropdb -U $(DB_USER) --if-exists --force $(DB_NAME) && echo "Dropped $(DB_NAME)"
	@$(MAKE) --no-print-directory db-start

db-stop: ## Stop the local PostgreSQL instance (its data is kept; make db-start starts it again)
	@if docker container inspect $(DB_CONTAINER) >/dev/null 2>&1; then \
		docker stop $(DB_CONTAINER) >/dev/null && echo "Stopped $(DB_CONTAINER); make db-start starts it again"; \
	else \
		echo "No $(DB_CONTAINER) container to stop"; \
	fi

# Starts DB_CONTAINER, creating it the first time, and waits until it takes connections. It refuses while another
# container publishes DB_PORT, or runs on DB_DATA_DIR: two servers on one data directory corrupt it.
# Docker fixes a container's image, port and mounts when it creates it, and docker start keeps them, so a container made
# with another DB_IMAGE, DB_PORT or DB_DATA_DIR is removed and created again. Its data is in the directory it mounted,
# which is kept.
_db-up:
	@for c in $$(docker ps --format '{{.Names}}'); do \
		[ "$$c" != "$(DB_CONTAINER)" ] || continue; \
		if docker port "$$c" | grep -q ":$(DB_PORT)$$"; then \
			echo "ERROR: $$c publishes port $(DB_PORT). Stop it, or run make db-start DB_PORT=<port> and set DBMS_URL to match" >&2; \
			exit 1; \
		fi; \
		if docker inspect --format '{{range .Mounts}}{{println .Source}}{{end}}' "$$c" | grep -qxF "$(DB_DATA_DIR)"; then \
			echo "ERROR: $$c is running on $(DB_DATA_DIR). Stop it first: two servers on one data directory corrupt it" >&2; \
			exit 1; \
		fi; \
	done
	@want="$(DB_IMAGE) 127.0.0.1:$(DB_PORT) $(DB_DATA_DIR)"; \
	if docker container inspect $(DB_CONTAINER) >/dev/null 2>&1; then \
		made=$$(docker inspect --format \
			'{{.Config.Image}} {{range .HostConfig.PortBindings}}{{range .}}{{.HostIp}}:{{.HostPort}}{{end}}{{end}} {{range .Mounts}}{{.Source}}{{end}}' \
			$(DB_CONTAINER)) || exit 1; \
		if [ "$$made" != "$$want" ]; then \
			printf '%s was made with\n  %s\nso it is made again with\n  %s\n' "$(DB_CONTAINER)" "$$made" "$$want"; \
			docker stop $(DB_CONTAINER) >/dev/null && docker rm $(DB_CONTAINER) >/dev/null || exit 1; \
		fi; \
	fi
	@if docker container inspect $(DB_CONTAINER) >/dev/null 2>&1; then \
		docker start $(DB_CONTAINER) >/dev/null || exit 1; \
	else \
		mkdir -p "$(DB_DATA_DIR)" && \
		docker run -d --name $(DB_CONTAINER) \
			-e POSTGRES_USER=$(DB_USER) -e POSTGRES_PASSWORD=$(DB_PASSWORD) \
			-p 127.0.0.1:$(DB_PORT):5432 -v "$(DB_DATA_DIR):/var/lib/postgresql" \
			--restart unless-stopped $(DB_IMAGE) >/dev/null || exit 1; \
	fi
	@# Probe over TCP: the image's first-run init server listens only on the socket, then restarts.
	@tries=0; \
	until docker exec $(DB_CONTAINER) pg_isready -q -h 127.0.0.1 -U $(DB_USER) 2>/dev/null; do \
		tries=$$((tries + 1)); \
		if [ $$tries -ge 60 ]; then \
			echo "ERROR: $(DB_CONTAINER) took no connections within a minute. Its log ends:" >&2; \
			docker logs --tail 20 $(DB_CONTAINER) >&2; \
			exit 1; \
		fi; \
		sleep 1; \
	done

# These use the database that DBMS_URL, DBMS_USERNAME and DBMS_PASSWORD name, in secrets/secrets.env or the shell, and
# make db-start's without them.
dbinfo: ## Show Flyway migration status
	./gradlew flywayInfo

dbclean: ## Drop all objects in the database on localhost:5432 via Flyway
	./gradlew flywayClean

dbmigrate: ## Run Flyway migrations
	./gradlew flywayMigrate

dbvalidate: ## Validate applied migrations against scripts
	./gradlew flywayValidate

lint: ## Run Kotlinter and detekt
	./gradlew lintKotlin detekt

detekt: ## Run detekt static analysis
	./gradlew detekt

detekt-baseline: ## Generate detekt baseline file
	./gradlew detektBaseline

# Online audits need a GitHub token, taken from GH_TOKEN or the gh CLI. zizmor rejects an empty token
# outright, so GH_TOKEN is set only when one is found; otherwise zizmor runs its offline audits alone.
zizmor: ## Audit GitHub Actions workflows with zizmor
	@token="$${GH_TOKEN:-$$(gh auth token 2>/dev/null)}"; \
	if [ -n "$$token" ]; then GH_TOKEN="$$token" uvx zizmor@latest .; else uvx zizmor@latest .; fi

# Not part of ci, since no pull request or push runs it: a new advisory would fail them all. advisories.yml runs it
# weekly, and make release before it builds.
advisories: ## Check the shipped libraries against security advisories (needs gh, logged in)
	./gradlew advisories

depends: ## Show project dependency tree
	./gradlew dependencies

# The root project's dependencyUpdates already checks every module's configurations. Each module has the task
# too, so an unqualified `dependencyUpdates` printed the same report once per project.
versions: ## List the dependencies with newer versions, and any that could not be checked
	./gradlew :dependencyUpdates --no-configuration-cache --no-parallel

versions-all: ## The plugin's full dependency report, up-to-date dependencies included
	./gradlew :dependencyUpdates --no-configuration-cache --no-parallel --output-formatter=plain

kdocs: ## Generate Dokka HTML documentation
	./gradlew dokkaGeneratePublicationHtml

check-site:  ## Check for outdated website dependencies
	cd $(WEBSITE_DIR) && env -u VIRTUAL_ENV uv lock --upgrade --dry-run

upgrade-site:  ## Upgrade the website dependencies
	cd $(WEBSITE_DIR) && env -u VIRTUAL_ENV uv lock --upgrade

clean-docs: ## Remove generated website artifacts
	rm -rf website/readingbat-core/site website/readingbat-core/.cache

site: clean-docs ## Serve the docs site locally with zensical
	(cd website/readingbat-core && uv run zensical serve)

publish-local: _require-version ## Publish artifacts to the local Maven repo
	./gradlew publishToMavenLocal

publish-local-snapshot: _require-version ## Publish a -SNAPSHOT to the local Maven repo
	./gradlew -PoverrideVersion=$(VERSION)-SNAPSHOT publishToMavenLocal

publish-snapshot: _require-version _check-gpg-env _check-maven-central-env ## Publish a signed -SNAPSHOT to Maven Central
	$(GPG_ENV) $(MAVEN_CENTRAL_ENV) ./gradlew -PoverrideVersion=$(VERSION)-SNAPSHOT publishToMavenCentral

publish-maven-central: _require-version _check-gpg-env _check-maven-central-env ## Publish and release a signed version to Maven Central
	$(GPG_ENV) $(MAVEN_CENTRAL_ENV) ./gradlew publishAndReleaseToMavenCentral

# Publishes nothing: it fails unless this checkout is fit to publish VERSION. The local checks run first, then the
# network ones (GitHub's CI checks for HEAD, Maven Central). Each of RELEASE_NOTES_FILES needs a dated VERSION section
# and a compare link from the previous release, the CHANGELOG section below VERSION's, whose tag those links compare
# from. Every CI check passing isn't enough, since with [skip ci] or a disabled workflow a lone third-party check can
# be the whole list: each RELEASE_REQUIRED_JOBS job must also have run for HEAD and passed. Every pull request merged
# since the last release must pass release-prs. And Maven Central must answer that each artifact is missing, since an
# unreachable Maven Central is no sign that VERSION is unpublished.
release-check: _require-final-version _check-gpg-env _check-maven-central-env ## Fail unless this checkout is fit to publish VERSION
	@test -z "$$(git status --porcelain)" \
		|| { echo "ERROR: the working tree is dirty; commit or stash first" >&2; exit 1; }
	@branch=$$(git rev-parse --abbrev-ref HEAD); [ "$$branch" = "$(RELEASE_BRANCH)" ] \
		|| { echo "ERROR: releases are cut from $(RELEASE_BRANCH), not $$branch" >&2; exit 1; }
	@[ "$$(git config --get gpg.format)" = ssh ] && [ -n "$$(git config --get user.signingkey)" ] \
		|| { echo "ERROR: git can't sign the release tag with an SSH key (gpg.format ssh, user.signingkey);" \
			"see Signed commits in AGENTS.md" >&2; exit 1; }
	@git fetch -q origin $(sort $(RELEASE_BRANCH) $(RELEASED_BRANCH)) \
		&& [ "$$(git rev-parse HEAD)" = "$$(git rev-parse origin/$(RELEASE_BRANCH))" ] \
		|| { echo "ERROR: HEAD is not origin/$(RELEASE_BRANCH); pull or push first" >&2; exit 1; }
	@git merge-base --is-ancestor origin/$(RELEASED_BRANCH) HEAD \
		|| { echo "ERROR: origin/$(RELEASED_BRANCH) has commits HEAD lacks, so it can't fast-forward to the release;" \
			"merge it into $(RELEASE_BRANCH) first (see Hotfixes in AGENTS.md)" >&2; exit 1; }
	@grep -qE '^## \[$(VERSION_RE)\] - [0-9]{4}-[0-9]{2}-[0-9]{2}$$' CHANGELOG.md \
		|| { echo "ERROR: CHANGELOG.md has no dated '## [$(VERSION)] - YYYY-MM-DD' section" >&2; exit 1; }
	@for f in RELEASE_NOTES.md $(SITE_DIR)/docs/release-notes.md; do \
		grep -qE '^## v$(VERSION_RE) — [0-9]{4}-[0-9]{2}-[0-9]{2}$$' "$$f" \
			|| { echo "ERROR: $$f has no dated '## v$(VERSION) — YYYY-MM-DD' section" >&2; exit 1; }; \
	done
	@prev=$$(awk -v h='## [$(VERSION)]' 'f && /^## \[/ { sub(/^## \[/, ""); sub(/\].*/, ""); print; exit } index($$0, h) == 1 { f = 1 }' CHANGELOG.md); \
	[ -n "$$prev" ] || { echo "ERROR: CHANGELOG.md has no release section below [$(VERSION)]" >&2; exit 1; }; \
	git rev-parse -q --verify "refs/tags/$$prev^{commit}" >/dev/null \
		|| { echo "ERROR: the previous release, $$prev, has no tag for the full changelog links to compare from" >&2; exit 1; }; \
	missing=$$(for f in $(RELEASE_NOTES_FILES); do grep -qF "compare/$$prev...$(VERSION)" "$$f" || echo "  $$f"; done); \
	[ -z "$$missing" ] || { printf 'ERROR: no compare/%s...$(VERSION) link, the full changelog, in:\n%s\n' "$$prev" "$$missing" >&2; exit 1; }
	@tagged=$$(git rev-parse -q --verify "refs/tags/$(VERSION)^{commit}"); \
	[ -z "$$tagged" ] || [ "$$tagged" = "$$(git rev-parse HEAD)" ] \
		|| { echo "ERROR: tag $(VERSION) points at another commit" >&2; exit 1; }
	@docker info >/dev/null 2>&1 \
		|| { echo "ERROR: Docker isn't running; the tests make release runs need it for their PostgreSQL container" >&2; exit 1; }
	@runs=$$(gh api "repos/{owner}/{repo}/commits/$$(git rev-parse HEAD)/check-runs" --paginate \
		--jq '.check_runs[] | "\(.status) \(.conclusion) \(.name)"') \
		|| { echo "ERROR: could not read HEAD's CI checks from GitHub; is gh logged in?" >&2; exit 1; }; \
	[ -n "$$runs" ] || { echo "ERROR: no CI checks have run for HEAD" >&2; exit 1; }; \
	failed=$$(echo "$$runs" | grep -Ev '^completed (success|skipped|neutral) ' | sed 's/^/  /'); \
	[ -z "$$failed" ] || { printf 'ERROR: CI has not passed for HEAD:\n%s\n' "$$failed" >&2; exit 1; }
	@wfruns=$$(gh api "repos/{owner}/{repo}/actions/runs?head_sha=$$(git rev-parse HEAD)&per_page=100" \
		--jq '.workflow_runs[] | "\(.id) \(.path | sub(".*/"; ""))"') \
		|| { echo "ERROR: could not read HEAD's workflow runs from GitHub; is gh logged in?" >&2; exit 1; }; \
	jobs=$$(echo "$$wfruns" | while read -r id wf; do \
			[ -n "$$id" ] || continue; \
			gh api "repos/{owner}/{repo}/actions/runs/$$id/jobs?per_page=100" \
				--jq ".jobs[] | \"$$wf/\(.name) \(.conclusion)\"" || exit 1; \
		done) \
		|| { echo "ERROR: could not read the jobs of HEAD's workflow runs from GitHub" >&2; exit 1; }; \
	missing=$$(echo '$(RELEASE_REQUIRED_JOBS)' | tr ';' '\n' | sed 's/^ *//' | while read -r job; do \
		echo "$$jobs" | grep -qFx "$$job success" || echo "  $$job"; done); \
	[ -z "$$missing" ] || { printf 'ERROR: required CI jobs have not passed for HEAD:\n%s\n' "$$missing" >&2; exit 1; }
	@$(MAKE) --no-print-directory release-prs
	@for a in $(MAVEN_ARTIFACTS); do \
		code=$$(curl -s -o /dev/null -I -w '%{http_code}' "$(MAVEN_CENTRAL_URL)/$$a/$(VERSION)/$$a-$(VERSION).pom"); \
		case "$$code" in \
			404) ;; \
			200) echo "ERROR: $(MAVEN_GROUP):$$a:$(VERSION) is already on Maven Central; bump the version" >&2; exit 1;; \
			*) echo "ERROR: could not tell whether $(MAVEN_GROUP):$$a:$(VERSION) is on Maven Central (HTTP $$code)" >&2; exit 1;; \
		esac; \
	done
	@echo "Ready to release $(VERSION) from $$(git rev-parse --short HEAD)"

# The pull requests merged since the last release, the one Maven Central lists, and where each came from: every commit
# signed by a key in git's gpg.ssh.allowedSignersFile, a GitHub merge of its base branch into it, or Dependabot's,
# whose changes it summarizes to be read (see Signed commits in AGENTS.md); the pull request that brings the last
# release skips the commits it holds. It fails on any other commit, unless RELEASE_ACCEPT_PRS names its pull request, on
# a pull request merged into a branch MERGE_BRANCHES doesn't name, and on a merged commit that holds more than its pull
# request's changes. RELEASE_SHA is the commit to release.
release-prs: ## List the pull requests merged since the last release; fail unless their commits are signed
	@scripts/release-prs.sh "$(MAVEN_CENTRAL_URL)/$(firstword $(MAVEN_ARTIFACTS))/maven-metadata.xml" \
		"$(RELEASE_SHA)" "$(MERGE_BRANCHES)" "$(RELEASE_ACCEPT_PRS)"

# `release` passes RELEASE_SHA, the HEAD that release-check vetted and the build and tests ran on. The pull requests
# that commit holds are listed again here, after ci-build's output, so they are on screen when it asks.
_confirm-release:
	@[ "$$(git rev-parse HEAD)" = "$(RELEASE_SHA)" ] \
		|| { echo "ERROR: HEAD moved off $(RELEASE_SHA) during the release; nothing published" >&2; exit 1; }
	@test -z "$$(git status --porcelain)" \
		|| { echo "ERROR: the working tree changed during the release; nothing published" >&2; exit 1; }
	@echo
	@$(MAKE) --no-print-directory release-prs RELEASE_SHA=$(RELEASE_SHA)
	@echo
	@echo "About to publish $(VERSION) to Maven Central from $$(git rev-parse --short HEAD). A Maven Central release can't be removed."
	@for a in $(MAVEN_ARTIFACTS); do echo "  $(MAVEN_GROUP):$$a:$(VERSION)"; done
	@printf 'Have you read the pull requests above? Continue? [y/N] ' && read ans && [ "$$ans" = "y" ] \
		|| { echo "Nothing published."; exit 1; }

# Each step runs only if the one before it passed, so nothing is published until the checkout passes release-check,
# the advisory check, and the build and full test suite (ci-build, what test.yml runs). The confirmation lists the pull
# requests merged since the last release, and refuses if HEAD moved after release-check. Once confirmed, it publishes to
# Maven Central and then pushes the release tag, so the tag never names a version Maven Central lacks. Master moves last
# (release-promote), since its push deploys the docs site, release notes included, which tells readers to use VERSION.
# The GitHub release is printed as the next step. After a partial release, finish with the remaining targets:
# release-check refuses a version already published.
release: ## Gate, build, test, publish VERSION to Maven Central (asks first), push its tag, then move master to it
	$(MAKE) release-check
	$(MAKE) advisories
	$(MAKE) ci-build
	@$(MAKE) --no-print-directory _confirm-release RELEASE_SHA=$(RELEASE_SHA)
	$(MAKE) publish-maven-central
	$(MAKE) release-tag
	$(MAKE) release-promote
	@echo; \
	echo "Published $(VERSION) to Maven Central, pushed its tag, and $(RELEASED_BRANCH) is the release, which deploys"; \
	echo "the docs site. Next: create the GitHub release (tag $(VERSION), title v$(VERSION)). Its description is"; \
	echo "RELEASE_NOTES.md's $(VERSION) section, which ends with the Full Changelog link:"; \
	echo "  make -s release-notes | gh release create $(VERSION) --verify-tag --title v$(VERSION) --notes-file -"; \
	if [ "$(RELEASE_BRANCH)" = "$(RELEASED_BRANCH)" ]; then \
		echo "Then merge $(RELEASED_BRANCH) into develop, through a branch of develop (see Hotfixes in AGENTS.md)."; \
	fi

# Tags HEAD as VERSION with an annotated tag signed with the maintainer's SSH key, which the next release's release-prs
# verifies (see Signed commits in AGENTS.md), and pushes the tag. 3.7.0 and earlier have lightweight tags. make release
# runs it once Maven Central has the release; the GitHub release then attaches to it. A tag already on HEAD, from a
# release that stopped partway, is pushed again once it verifies; one on another commit fails, as release-check does.
release-tag: _require-version ## Tag HEAD as VERSION with a signed tag and push it (make release runs it after publishing)
	@tagged=$$(git rev-parse -q --verify "refs/tags/$(VERSION)^{commit}"); \
	if [ -z "$$tagged" ]; then \
		git tag -s "$(VERSION)" -m "Release $(VERSION)" || exit 1; \
	elif [ "$$tagged" != "$$(git rev-parse HEAD)" ]; then \
		echo "ERROR: tag $(VERSION) points at another commit" >&2; exit 1; \
	fi; \
	git $(VERIFY_SSH) verify-tag "$(VERSION)" >/dev/null 2>&1 \
		|| { echo "ERROR: tag $(VERSION) isn't signed by a key in gpg.ssh.allowedSignersFile; delete it with" \
			"git tag -d $(VERSION) and run make release-tag again" >&2; exit 1; }; \
	git push --quiet origin "refs/tags/$(VERSION)" \
		&& echo "Tagged $$(git rev-parse --short HEAD) as $(VERSION) with a signed tag and pushed it"

# Fast-forwards RELEASED_BRANCH to HEAD, which deploys the docs site from it. The push is never forced, so it fails
# rather than drop a commit the release lacks, such as a hotfix merged since release-check; master's branch protection
# lets only an admin push to it. It also fails unless HEAD is on RELEASE_BRANCH and carries VERSION's tag, signed by a
# key in gpg.ssh.allowedSignersFile, which release-tag pushes only once Maven Central has the version, so it can't move
# master to anything but a published release. On a hotfix release from master, it has nothing to push.
release-promote: _require-final-version ## Fast-forward master to the release (make release runs it last)
	@git fetch -q origin $(sort $(RELEASE_BRANCH) $(RELEASED_BRANCH)) \
		&& git merge-base --is-ancestor HEAD origin/$(RELEASE_BRANCH) \
		|| { echo "ERROR: HEAD is not on origin/$(RELEASE_BRANCH), which releases are cut from" >&2; exit 1; }
	@[ "$$(git rev-parse -q --verify "refs/tags/$(VERSION)^{commit}")" = "$$(git rev-parse HEAD)" ] \
		|| { echo "ERROR: HEAD isn't tagged $(VERSION); make release-tag tags it" >&2; exit 1; }
	@git $(VERIFY_SSH) verify-tag "$(VERSION)" >/dev/null 2>&1 \
		|| { echo "ERROR: tag $(VERSION) isn't signed by a key in gpg.ssh.allowedSignersFile" >&2; exit 1; }
	@git push --quiet origin "HEAD:refs/heads/$(RELEASED_BRANCH)" \
		&& echo "Fast-forwarded $(RELEASED_BRANCH) to $$(git rev-parse --short HEAD), the $(VERSION) release"

# The GitHub release's description: RELEASE_NOTES.md's VERSION section, from below its heading to the --- that ends
# it, with blank lines at either end trimmed. It ends with the Full Changelog link, as a release description should.
release-notes: _require-version ## Print RELEASE_NOTES.md's VERSION section, the GitHub release's description
	@awk -v h='## v$(VERSION) ' 'index($$0, h) == 1 { f = 1; next } f && (/^---$$/ || /^## /) { exit } f { a[++n] = $$0 } END { s = 1; while (s <= n && a[s] == "") s++; e = n; while (e >= s && a[e] == "") e--; if (e < s) exit 1; for (i = s; i <= e; i++) print a[i] }' RELEASE_NOTES.md \
		|| { echo "ERROR: RELEASE_NOTES.md has no '## v$(VERSION) — YYYY-MM-DD' section" >&2; exit 1; }

upgrade-wrapper: _require-gradle-version ## Upgrade the Gradle wrapper to the catalog version
	# Gradle's documented upgrade procedure: the first run rewrites
	# gradle-wrapper.properties using the *old* wrapper jar; the second run
	# regenerates the wrapper itself with the new version.
	./gradlew wrapper --gradle-version=$(GRADLE_VERSION) --distribution-type=bin
	./gradlew wrapper --gradle-version=$(GRADLE_VERSION) --distribution-type=bin

_check-gpg-env:
	@if [ -z "$$GPG_SIGNING_KEY_ID" ]; then \
		echo "ERROR: GPG_SIGNING_KEY_ID is not set" >&2; exit 1; \
	fi
	@if ! gpg --list-secret-keys "$$GPG_SIGNING_KEY_ID" >/dev/null 2>&1; then \
		echo "ERROR: no GPG secret key found for GPG_SIGNING_KEY_ID=$$GPG_SIGNING_KEY_ID" >&2; exit 1; \
	fi
	@if ! security find-generic-password -a "gpg-signing" -s "gradle-signing-password" -w >/dev/null 2>&1; then \
		echo "ERROR: keychain entry 'gradle-signing-password' (account 'gpg-signing') not found" >&2; exit 1; \
	fi

# Fails, naming the keychain entry and never its value, when either of Maven Central's credentials is missing or empty
_check-maven-central-env:
	@for entry in maven-central-username maven-central-password; do \
		if [ -z "$$(security find-generic-password -a 'maven-central' -s "$$entry" -w 2>/dev/null)" ]; then \
			echo "ERROR: keychain entry '$$entry' (account 'maven-central') is missing or empty; add it with: security add-generic-password -a maven-central -s $$entry -U -w" >&2; \
			exit 1; \
		fi; \
	done

_require-version:
	@[ -n "$(VERSION)" ] || { echo "ERROR: Could not determine project version from gradle.properties" >&2; exit 1; }

_require-final-version: _require-version
	@case "$(VERSION)" in *SNAPSHOT*|*-rc*|*-beta*|*-alpha*) \
		echo "ERROR: $(VERSION) is a pre-release; make release publishes final versions" >&2; exit 1;; esac

_require-gradle-version:
	@[ -n "$(GRADLE_VERSION)" ] || { echo "ERROR: Could not determine gradle version from gradle/libs.versions.toml" >&2; exit 1; }
