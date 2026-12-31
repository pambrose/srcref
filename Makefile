.PHONY: default help build-all stop clean build tests ci run refresh \
	fatjar uber run-docker build-docker docker-scan docker-prebuild docker-push docker-verify \
	release release-check release-promote _confirm-release log restart deploy served-version dist \
	versions versions-all kdocs coverage coverage-html coverage-xml coverage-log \
	coverage-open coverage-packages coverage-clean coverage-verify check-site upgrade-site clean-site site \
	publish-local publish-local-snapshot publish-snapshot publish-maven-central \
	upgrade-wrapper lint detekt detekt-baseline zizmor advisories \
	_buildx _check-ci _check-gpg-env _check-maven-central-env \
	_require-version _require-final-version _require-gradle-version

VERSION := $(shell sed -n 's/^version=\(.*\)/\1/p' gradle.properties)
GRADLE_VERSION := $(shell sed -n 's/^gradle-wrapper = "\(.*\)"/\1/p' gradle/libs.versions.toml)

# buildx records linux/arm64/v8 as linux/arm64 in the image index, so docker-verify looks for that form.
PLATFORMS := linux/amd64,linux/arm64
IMAGE_NAME := pambrose/srcref
# The image docker-scan builds into the local Docker. It isn't an $(IMAGE_NAME) tag, so a stray `docker push` can't
# send it to Docker Hub.
LOCAL_IMAGE := srcref:local

# `make release` publishes only from a clean, up-to-date checkout of this branch whose GitHub CI has passed: develop,
# where pull requests go, or master for a hotfix (RELEASE_BRANCH=master; see Hotfixes in AGENTS.md).
RELEASE_BRANCH ?= develop
# The default branch, which holds the last release and which the docs site deploys from. `make release` fast-forwards it
# to the release (release-promote), and nothing else moves it but a hotfix/ branch's pull request.
RELEASED_BRANCH := master
MAVEN_CENTRAL_URL := https://repo1.maven.org/maven2/com/pambrose/srcref
# The files "Version Management" in AGENTS.md bumps to the new version; release-check fails if one doesn't mention
# VERSION. Keep the two lists in step.
RELEASE_VERSION_FILES := README.md website/srcref/docs/api.md website/srcref/docs/getting-started.md
# HEAD when make started. `release` passes it on to `_confirm-release`, which publishes nothing if HEAD has moved
# since release-check vetted it.
RELEASE_SHA := $(shell git rev-parse HEAD 2>/dev/null)
# The files `make release` names, when they changed, before any of the release's code runs here (_review-release): those
# that run while it builds and publishes, including buildSrc and build-logic, which Gradle builds and runs if they exist,
# and .gitattributes, which changes how git checks files out.
RELEASE_REVIEW_PATHS := '*.gradle.kts' '*.gradle' '*gradle.properties' gradle gradlew buildSrc build-logic Makefile \
	Dockerfile .gitattributes
# Prints its input with every control and format character as a visible <U+XXXX> code: escape sequences, carriage
# returns, bidi overrides, zero-width characters, and Unicode's line and paragraph separators, which could otherwise
# hide, move, reorder, or recolor what the review shows. A line that isn't UTF-8 shows each byte outside printable ASCII
# as <XX> instead.
REVIEW_ESCAPE = perl -ne 'if (utf8::decode($$_)) { \
	s/([^\t\n\P{C}]|[\x{2028}\x{2029}])/sprintf("<U+%04X>", ord $$1)/ge; utf8::encode($$_) \
	} else { s/([^\t\n\x20-\x7E])/sprintf("<%02X>", ord $$1)/ge } print'

WEBSITE_DIR := website
SITE_DIR := $(WEBSITE_DIR)/srcref

GPG_ENV := \
	ORG_GRADLE_PROJECT_signingInMemoryKey="$$(gpg --armor --export-secret-keys $$GPG_SIGNING_KEY_ID)" \
	ORG_GRADLE_PROJECT_signingInMemoryKeyId="$$GPG_SIGNING_KEY_ID" \
	ORG_GRADLE_PROJECT_signingInMemoryKeyPassword=$$(security find-generic-password -a "gpg-signing" -s "gradle-signing-password" -w)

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
		/^[a-zA-Z0-9_-]+:.*?## / {printf "  \033[36m%-24s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)

# .NOTPARALLEL ignores its prerequisites — its presence forces the whole Makefile to run
# serially under -j. Recipes here mostly wrap Gradle (which manages its own parallelism),
# so serial top-level execution is what we want.
.NOTPARALLEL:

build-all: clean fatjar  ## Clean, then build the fat JAR

stop:  ## Stop the Gradle daemon
	./gradlew --stop

clean:  ## Remove Gradle build outputs
	./gradlew clean

build:  ## Build without running tests
	./gradlew build -x test

lint:  ## Run kotlinter and detekt
	./gradlew lintKotlin detekt

detekt:  ## Run detekt static analysis
	./gradlew detekt

detekt-baseline:  ## Regenerate the detekt baseline
	./gradlew :srcref-server:detektBaseline

zizmor:  ## Audit GitHub Actions workflows and Dependabot config with zizmor
	uvx zizmor .

advisories:  ## Check the library's and the server's libraries against security advisories (needs gh, logged in)
	./gradlew advisories

coverage:  ## Generate HTML and XML coverage reports
	./gradlew koverHtmlReport koverXmlReport

coverage-html:  ## Generate HTML coverage report (Kover)
	./gradlew koverHtmlReport

coverage-xml:  ## Generate XML coverage report (Kover)
	./gradlew koverXmlReport

coverage-log:  ## Print Kover coverage log
	./gradlew koverLog

coverage-verify:  ## Verify coverage rules (Kover)
	./gradlew koverVerify

coverage-open: coverage-html  ## Open HTML coverage report in browser
	open build/reports/kover/html/index.html

coverage-packages: coverage-xml  ## Print per-package coverage summary
	@python3 scripts/coverage_packages.py

coverage-clean:  ## Clean all coverage artifacts
	./gradlew cleanAllTests
	rm -rf build/reports/kover build/kover

tests:  ## Run all tests and checks
	./gradlew --rerun-tasks check

# The build steps of the three GitHub Actions workflows, run on the working tree (uncommitted changes included):
# tests.yml without the Codecov upload, docs.yml without the Pages deploy, and zizmor.yml. --rerun-tasks, as in
# `tests`, makes every check run rather than be skipped as up to date. zizmor fails here on any finding, where CI only
# uploads them to code scanning.
ci:  ## Run the CI workflows' build steps locally (tests, docs site, zizmor), without uploading or deploying
	# tests.yml
	./gradlew --rerun-tasks check koverXmlReport
	# docs.yml
	./gradlew dokkaGeneratePublicationHtml
	cd $(SITE_DIR) && uv run zensical build --clean
	cp -r srcref-core/build/dokka/html $(SITE_DIR)/site/api-docs
	# zizmor.yml
	$(MAKE) zizmor

run:  ## Run the dev server (port 8080)
	./gradlew run

refresh:  ## Refresh Gradle dependencies
	./gradlew --refresh-dependencies

fatjar: build  ## Build the fat JAR
	./gradlew buildFatJar

uber: fatjar  ## Build and run the fat JAR
	java -jar srcref-server/build/libs/srcref-all.jar

run-docker: _require-version  ## Run the published Docker image locally
	docker run --rm --env-file=docker_env_vars -p 8080:8080 pambrose/srcref:$(VERSION)

build-docker: _require-version build  ## Build the Docker image
	docker build -t pambrose/srcref:$(VERSION) .

# Scans the image, not just its base: the libraries inside srcref-all.jar are only visible here. --load puts the image
# into the local Docker, which a docker-container builder, like the one _buildx selects, otherwise keeps to itself; it
# builds for this machine's platform only. CI's Security workflow scans with Trivy, so the two can disagree.
docker-scan: fatjar  ## Build the image locally as srcref:local, then list its CVEs with Docker Scout
	docker buildx build --load -t $(LOCAL_IMAGE) .
	docker scout cves $(LOCAL_IMAGE)

# Builds every platform into the buildx builder's cache and pushes nothing, so `release` finds a broken image build
# before it publishes anything, and the docker-push after its prompt is mostly cache hits. --no-cache makes the
# Dockerfile's `apk upgrade` run again: the builder otherwise reuses that layer until the base image's digest changes, so
# a release could ship older Alpine packages than the ones CI's image scan passed. docker-push leaves it out, so it ships
# the layers built here.
docker-prebuild: _require-version fatjar _buildx  ## Build the multi-arch Docker image without pushing it
	docker buildx build --no-cache --platform $(PLATFORMS) --output type=cacheonly .

docker-push: _require-final-version fatjar _buildx  ## Build and push multi-arch Docker image
	# buildx rebuilds for both architectures, so a prior single-arch `build-docker` would be wasted work.
	docker buildx build --platform $(PLATFORMS) --push -t $(IMAGE_NAME):latest -t $(IMAGE_NAME):$(VERSION) .

docker-verify: _require-version  ## Check the published VERSION image has all PLATFORMS and latest matches it
	@out=$$(docker buildx imagetools inspect $(IMAGE_NAME):$(VERSION)) || exit 1; \
	for platform in $$(echo $(PLATFORMS) | tr ',' ' '); do \
		echo "$$out" | grep -q "Platform: *$$platform" \
			|| { echo "ERROR: $(IMAGE_NAME):$(VERSION) is missing $$platform" >&2; exit 1; }; \
	done; \
	latest=$$(docker buildx imagetools inspect $(IMAGE_NAME):latest | grep -m1 '^Digest:'); \
	[ "$$latest" = "$$(echo "$$out" | grep -m1 '^Digest:')" ] \
		|| { echo "ERROR: $(IMAGE_NAME):latest is not $(IMAGE_NAME):$(VERSION)" >&2; exit 1; }; \
	echo "$(IMAGE_NAME):$(VERSION) (and :latest) published for $(PLATFORMS)"

# Publishes nothing: it fails unless this checkout is fit to publish VERSION. The local checks run first, then the
# network ones (origin, GitHub's CI checks for HEAD, Docker Hub, Maven Central).
release-check: _require-final-version _check-gpg-env _check-maven-central-env  ## Fail unless this checkout is fit to publish VERSION
	@test -z "$$(git status --porcelain)" \
		|| { echo "ERROR: the working tree is dirty; commit or stash first" >&2; exit 1; }
	@branch=$$(git rev-parse --abbrev-ref HEAD); [ "$$branch" = "$(RELEASE_BRANCH)" ] \
		|| { echo "ERROR: releases are cut from $(RELEASE_BRANCH), not $$branch" >&2; exit 1; }
	@grep -q '^## \[$(VERSION)\]' CHANGELOG.md \
		|| { echo "ERROR: CHANGELOG.md has no [$(VERSION)] section" >&2; exit 1; }
	@grep -q '^## \[v$(VERSION)\]' RELEASE_NOTES.md \
		|| { echo "ERROR: RELEASE_NOTES.md has no [v$(VERSION)] section" >&2; exit 1; }
	@missing=$$(for f in $(RELEASE_VERSION_FILES); do grep -qF '$(VERSION)' "$$f" || echo "  $$f"; done); \
	[ -z "$$missing" ] \
		|| { printf 'ERROR: not bumped to $(VERSION) (see Version Management in AGENTS.md):\n%s\n' "$$missing" >&2; exit 1; }
	@docker info >/dev/null 2>&1 \
		|| { echo "ERROR: Docker isn't running; docker-push needs it" >&2; exit 1; }
	@git fetch -q origin $(sort $(RELEASE_BRANCH) $(RELEASED_BRANCH)) \
		&& [ "$$(git rev-parse HEAD)" = "$$(git rev-parse origin/$(RELEASE_BRANCH))" ] \
		|| { echo "ERROR: HEAD is not origin/$(RELEASE_BRANCH); pull or push first" >&2; exit 1; }
	@git merge-base --is-ancestor origin/$(RELEASED_BRANCH) HEAD \
		|| { echo "ERROR: origin/$(RELEASED_BRANCH) has commits HEAD lacks, so it can't fast-forward to the release;" \
			"merge it into $(RELEASE_BRANCH) first (see Hotfixes in AGENTS.md)" >&2; exit 1; }
	@tagged=$$(git rev-parse -q --verify "refs/tags/$(VERSION)^{commit}"); \
	[ -z "$$tagged" ] || [ "$$tagged" = "$$(git rev-parse HEAD)" ] \
		|| { echo "ERROR: tag $(VERSION) points at another commit" >&2; exit 1; }
	@$(MAKE) --no-print-directory _check-ci
	@! docker buildx imagetools inspect $(IMAGE_NAME):$(VERSION) >/dev/null 2>&1 \
		|| { echo "ERROR: $(IMAGE_NAME):$(VERSION) is already on Docker Hub; bump the version" >&2; exit 1; }
	@! curl -fsI "$(MAVEN_CENTRAL_URL)/$(VERSION)/srcref-$(VERSION).pom" >/dev/null 2>&1 \
		|| { echo "ERROR: com.pambrose:srcref:$(VERSION) is already on Maven Central; bump the version" >&2; exit 1; }
	@echo "Ready to release $(VERSION) from $$(git rev-parse --short HEAD)"

# Fails unless every check on HEAD has passed and every workflow run on it has finished, among them a passing push run
# of each workflow that pushes trigger. The checks aren't enough: GitHub lists one only once its job has started, and a
# Security run can wait for an earlier one, so all of those listed can have passed before the image scan begins. It
# ignores the Security workflow's published-image-scan, which scans the last release: only a new one clears what it
# finds.
_check-ci:
	@head=$$(git rev-parse HEAD); \
	checks=$$(gh api "repos/{owner}/{repo}/commits/$$head/check-runs" --paginate \
		--jq '.check_runs[] | "\(.status) \(.conclusion) \(.name)"') \
		&& runs=$$(gh api "repos/{owner}/{repo}/actions/runs?head_sha=$$head" --paginate \
			--jq '.workflow_runs[] | "\(.status) \(.conclusion) \(.event) \(.path)"') \
		|| { echo "ERROR: could not read HEAD's CI checks from GitHub; is gh logged in?" >&2; exit 1; }; \
	[ -n "$$checks" ] || { echo "ERROR: no CI checks have run for HEAD" >&2; exit 1; }; \
	failed=$$(echo "$$checks" | grep -Ev '^completed (success|skipped|neutral) | published-image-scan$$' \
		| sed 's/^/  /'); \
	[ -z "$$failed" ] || { printf 'ERROR: CI has not passed for HEAD:\n%s\n' "$$failed" >&2; exit 1; }; \
	unfinished=$$(echo "$$runs" | grep -v '^completed ' | sed 's/^/  /'; \
		for workflow in $$(grep -l '^  push:' .github/workflows/*.yml); do \
			echo "$$runs" | grep -qx "completed success push $$workflow" || echo "  no passing push run of $$workflow"; \
		done); \
	[ -z "$$unfinished" ] || { printf 'ERROR: CI has not finished for HEAD:\n%s\n' "$$unfinished" >&2; exit 1; }

# What _review-release asks GitHub, a page of 100 commits at a time, and the line it makes of each: a mark, the commit, its
# pull request, who opened that, who merged it, and the commit's title. A commit is marked ! unless the account gh is
# logged in as merged the pull request that made it.
define RELEASE_COMMITS_QUERY
query($$owner: String!, $$repo: String!, $$tag: String!, $$head: String!, $$endCursor: String) {
  viewer { login }
  repository(owner: $$owner, name: $$repo) { ref(qualifiedName: $$tag) { compare(headRef: $$head) {
    commits(first: 100, after: $$endCursor) {
      pageInfo { hasNextPage endCursor }
      nodes {
        oid message author { name }
        associatedPullRequests(first: 10) {
          nodes { number author { login } mergedBy { login } mergeCommit { oid } }
        }
      }
    }
  } } }
}
endef
define RELEASE_COMMITS_JQ
.data.viewer.login as $$me
| (.data.repository.ref.compare // error("GitHub cannot compare them")).commits.nodes[]
| .oid as $$oid
| ([.associatedPullRequests.nodes[] | select(.mergeCommit.oid == $$oid)] | first) as $$pr
| [ (if $$pr.mergedBy.login == $$me then "-" else "!" end), $$oid, (if $$pr then "#\($$pr.number)" else "no PR" end),
    ($$pr.author.login // .author.name // "?"), ($$pr.mergedBy.login // "nobody"),
    (.message | split("\n")[0] | sub(" \\(#[0-9]+\\)$$"; "")) ]
| @tsv
endef

# make advisories is the first step to run the release's code on this machine, its Gradle build, and
# publish-maven-central runs that again with the signing key and Maven Central login in its environment. CI passing
# doesn't say who wrote that code, so this lists every commit since the last release with the pull request that made it,
# names the build files they change, and asks before any of it runs. A marked commit is one to read first: you didn't
# merge it through a pull request. After a hotfix, the merge of master made on the merge-master-into-develop branch is
# marked too. It runs from the release's own Makefile, so it can't vouch for that: Releasing in AGENTS.md says to check
# the Makefile first.
#
# It starts from the latest release on Maven Central, which no GitHub token can change, rather than the nearest tag,
# which anyone who can push could plant after their commits. That release's tag must be in HEAD's history: fetch
# refuses to move a tag this clone already has, and a tag ruleset stops anyone moving or deleting one on GitHub.
# repo1.maven.org can be slow to list a new release, which only makes the list longer. GitHub's commits must be the ones
# git has here, so none can be missing from the list. Control and format characters show as codes (REVIEW_ESCAPE), so a
# title can't hide or rewrite part of it. It uses no pager, which would hold the question back until it's quit.
_review-release: export QUERY = $(RELEASE_COMMITS_QUERY)
_review-release: export COMMITS_JQ = $(RELEASE_COMMITS_JQ)
_review-release:
	@command -v perl >/dev/null || { echo "ERROR: the review needs perl (REVIEW_ESCAPE)" >&2; exit 1; }
	@git fetch -q --tags origin \
		|| { echo "ERROR: git fetch failed; if it refused to update a tag, that tag was moved on GitHub" >&2; exit 1; }
	@prev=$$(curl -fsS "$(MAVEN_CENTRAL_URL)/maven-metadata.xml" | sed -n 's:.*<release>\(.*\)</release>.*:\1:p'); \
	echo "$$prev" | grep -Eqx '[0-9]+\.[0-9]+\.[0-9]+' \
		|| { echo "ERROR: could not read the latest release of com.pambrose:srcref from Maven Central" >&2; exit 1; }; \
	git merge-base --is-ancestor "refs/tags/$$prev" HEAD 2>/dev/null \
		|| { echo "ERROR: tag $$prev, the latest release on Maven Central, isn't in HEAD's history" >&2; exit 1; }; \
	head=$$(git rev-parse HEAD); \
	commits=$$(gh api graphql --paginate -F owner='{owner}' -F repo='{repo}' -f tag="refs/tags/$$prev" \
			-f head="$$head" -f query="$$QUERY" --jq "$$COMMITS_JQ") \
		|| { echo "ERROR: could not list the commits since $$prev from GitHub; is gh logged in, and HEAD pushed?" >&2; \
			exit 1; }; \
	[ "$$(printf '%s\n' "$$commits" | cut -f 2 | sort)" = "$$(git rev-list "refs/tags/$$prev..$$head" | sort)" ] \
		|| { echo "ERROR: GitHub's commits since $$prev aren't the ones git has here" >&2; exit 1; }; \
	{ echo "Commits since $$prev, the latest release on Maven Central, oldest first:"; echo; \
		printf '%s\n' "$$commits" | awk -F '\t' \
			'BEGIN { row = "%1s %-9s %-7s %-18s %-18s %s\n"; printf row, "", "commit", "PR", "author", "merged by", "title" } \
			{ printf row, ($$1 == "!" ? "!" : ""), substr($$2, 1, 7), $$3, $$4, $$5, $$6; marked += ($$1 == "!") } \
			END { printf "\n%d commit%s, %d marked !\n", NR, (NR == 1 ? "" : "s"), marked; \
				if (marked) print "You did not merge the marked ones through a pull request: read them before going on." }'; \
		echo; echo "Build files they change (to read one: git diff $$prev HEAD -- <file>):"; \
		git --no-pager diff --stat=110 "refs/tags/$$prev" "$$head" -- $(RELEASE_REVIEW_PATHS); \
		echo; echo "Every change: https://github.com/pambrose/srcref/compare/$$prev...$$head"; \
	} | $(REVIEW_ESCAPE)
	@printf '\nDo you recognize every change above? [y/N] ' && read -r ans && [ "$$ans" = "y" ] \
		|| { echo "Nothing run or published."; exit 1; }

# `release` passes RELEASE_SHA, the HEAD that release-check vetted and the tests and image build ran on.
_confirm-release:
	@[ "$$(git rev-parse HEAD)" = "$(RELEASE_SHA)" ] \
		|| { echo "ERROR: HEAD moved off $(RELEASE_SHA) during the release; nothing published" >&2; exit 1; }
	@test -z "$$(git status --porcelain)" \
		|| { echo "ERROR: the working tree changed during the release; nothing published" >&2; exit 1; }
	@echo "About to publish $(VERSION) from $$(git rev-parse --short HEAD). A Maven Central release can't be removed."
	@echo "  Docker Hub:    $(IMAGE_NAME), tagged $(VERSION) and latest, for $(PLATFORMS)"
	@echo "  Maven Central: com.pambrose:srcref:$(VERSION)"
	@printf 'Continue? [y/N] ' && read -r ans && [ "$$ans" = "y" ] || { echo "Nothing published."; exit 1; }

# Each step runs only if the one before it passed. None of the release's code runs here until the checkout passes
# release-check and you've reviewed what changed since the last release (_review-release), and nothing is published
# until the advisory check, the tests, and a build of every image platform pass and HEAD is still the commit those ran
# on. Docker Hub goes before Maven Central: its tags can be overwritten, while a Maven Central release can't be removed.
# A pushed tag also shows on Docker Hub at once, whereas repo1.maven.org can take a while to list a new release, so
# release-check's Docker Hub check is the one that stops a second run. Master moves last, since its push deploys the
# docs site, which tells readers to install VERSION. After a partial release, finish with the remaining targets.
release:  ## Gate, review, test, build, publish VERSION, then move master to it (asks twice)
	$(MAKE) release-check
	@$(MAKE) --no-print-directory _review-release
	$(MAKE) advisories
	$(MAKE) tests
	$(MAKE) docker-prebuild
	@$(MAKE) --no-print-directory _confirm-release RELEASE_SHA=$(RELEASE_SHA)
	$(MAKE) docker-push
	$(MAKE) docker-verify
	$(MAKE) publish-maven-central
	$(MAKE) release-promote
	@prev=$$(git describe --tags --abbrev=0 --exclude '$(VERSION)' 2>/dev/null); \
	echo; \
	echo "Published $(VERSION) to Docker Hub and Maven Central (repo1.maven.org can take a while to list it), and"; \
	echo "$(RELEASED_BRANCH) is the release. Next:"; \
	echo "  1. Create the GitHub release (tag $(VERSION), title v$(VERSION)) with a summary that ends with"; \
	echo "     **Full Changelog**: https://github.com/pambrose/srcref/compare/$$prev...$(VERSION)"; \
	echo "     gh release create $(VERSION) --target $$(git rev-parse HEAD) --title v$(VERSION) --notes-file <notes>"; \
	echo "  2. make deploy"; \
	echo "  3. make served-version, once the new deployment is up; it should report $(VERSION)"; \
	if [ "$(RELEASE_BRANCH)" = "$(RELEASED_BRANCH)" ]; then \
		echo "  4. Merge $(RELEASED_BRANCH) into develop, through a branch of develop (see Hotfixes in AGENTS.md)"; \
	fi

# Fast-forwards RELEASED_BRANCH to HEAD. The push is never forced, so it fails rather than drop a commit the release
# lacks. Run by hand, to finish a partial release, it also fails unless HEAD is on RELEASE_BRANCH, VERSION is published,
# and VERSION's tag, if the GitHub release has made it, is HEAD; so it can't move master to work merged since a release.
release-promote: _require-final-version  ## Fast-forward master to the release (make release runs it last)
	@git fetch -q --tags origin $(sort $(RELEASE_BRANCH) $(RELEASED_BRANCH)) \
		&& git merge-base --is-ancestor HEAD origin/$(RELEASE_BRANCH) \
		|| { echo "ERROR: HEAD is not on origin/$(RELEASE_BRANCH), which releases are cut from" >&2; exit 1; }
	@tagged=$$(git rev-parse -q --verify "refs/tags/$(VERSION)^{commit}"); \
	[ -z "$$tagged" ] || [ "$$tagged" = "$$(git rev-parse HEAD)" ] \
		|| { echo "ERROR: $(VERSION) was released from another commit; check that one out" >&2; exit 1; }
	@$(MAKE) --no-print-directory docker-verify
	@git push --quiet origin "HEAD:refs/heads/$(RELEASED_BRANCH)" \
		&& echo "Fast-forwarded $(RELEASED_BRANCH) to $$(git rev-parse --short HEAD), the $(VERSION) release"

# The Railway targets act on the service this directory is linked to; run `railway link` once first.
# `make log LOG_LINES=500` fetches more lines.
LOG_LINES ?= 200

log:  ## Print the last LOG_LINES (default 200) lines of the Railway deployment log
	railway logs --deployment --lines $(LOG_LINES)

restart:  ## Restart the Railway deployment as-is (same image, nothing redeployed)
	railway restart

# --from-source pulls the latest image from the service's source; without it, redeploy reruns the deployed image.
deploy:  ## Redeploy on Railway with the latest image from the service's source
	railway redeploy --from-source

# The service deploys pambrose/srcref with no tag, so the image name doesn't give the version; this asks the running app's
# /version page, over the service's Railway domain, and adds the active deployment and image digest from `railway status`.
served-version:  ## Report the srcref version running on Railway, with its deployment time and image digest
	@svc=$$(railway service status --json) \
		|| { echo "ERROR: could not read the Railway service; run \`railway link\` first" >&2; exit 1; }; \
	dep=$$(echo "$$svc" | jq -r .deploymentId); \
	inst=$$(railway status --json | jq -c --arg dep "$$dep" \
		'[.environments.edges[].node.serviceInstances.edges[].node | select(.latestDeployment.id == $$dep)][0]'); \
	domain=$$(echo "$$inst" | jq -r '(.domains.serviceDomains + .domains.customDomains)[0].domain // empty'); \
	[ -n "$$domain" ] || { echo "ERROR: the Railway service has no domain" >&2; exit 1; }; \
	page=$$(curl -fsS --max-time 15 "https://$$domain/version") \
		|| { echo "ERROR: could not fetch https://$$domain/version" >&2; exit 1; }; \
	version=$$(echo "$$page" | grep -o 'Version: [^<]*' | head -1 | sed 's/^Version: //'); \
	released=$$(echo "$$page" | grep -o 'Release Date: [^<]*' | head -1 | sed 's/^Release Date: //'); \
	[ -n "$$version" ] || { echo "ERROR: no version found at https://$$domain/version" >&2; exit 1; }; \
	echo "$$inst" | jq -r --arg v "$$version" --arg r "$$released" --arg d "$$domain" \
		'.activeDeployments[0] as $$a | "Railway \(.serviceName) (\($$d))", "  Version:  \($$v) (released \($$r))", "  Deployed: \($$a.createdAt // "?") (deployment \($$a.id // "?"))", "  Image:    \($$a.meta.image // "?")@\($$a.meta.imageDigest // "?")"'; \
	[ "$$version" = "$(VERSION)" ] || echo "Note: this checkout is at $(VERSION)"

dist:  ## Install distribution via Gradle
	./gradlew installDist

# dependencyUpdates is marked incompatible with the configuration cache (build.gradle.kts), so a run with the cache on
# builds an entry only to discard it, and says so. --no-configuration-cache skips the cache for this run instead, and
# --no-parallel overrides gradle.properties, since the plugin doesn't support parallel execution.
# build.gradle.kts gives the task a formatter that lists only what is behind; versions-all names the plugin's own plain
# report, which also lists everything up to date.
versions:  ## List the dependencies with newer versions, and any that could not be checked
	./gradlew dependencyUpdates --no-configuration-cache --no-parallel

versions-all:  ## The plugin's full dependency report, up-to-date dependencies included
	./gradlew dependencyUpdates --no-configuration-cache --no-parallel --output-formatter=plain

kdocs:  ## Generate the library's KDoc HTML documentation
	./gradlew dokkaGeneratePublicationHtml

check-site:  ## Check for outdated website dependencies
	cd $(WEBSITE_DIR) && env -u VIRTUAL_ENV uv lock --upgrade --dry-run

upgrade-site:  ## Upgrade the website dependencies
	cd $(WEBSITE_DIR) && env -u VIRTUAL_ENV uv lock --upgrade

clean-site:  ## Remove generated docs site
	rm -rf $(SITE_DIR)/site
	rm -rf $(SITE_DIR)/.cache

site: clean-site  ## Serve the docs site locally
	cd $(SITE_DIR) && uv run zensical serve

publish-local: _require-version  ## Publish to local Maven repo (~/.m2)
	./gradlew publishToMavenLocal

publish-local-snapshot: _require-version  ## Publish a SNAPSHOT to local Maven repo
	./gradlew -PoverrideVersion=$(VERSION)-SNAPSHOT publishToMavenLocal

publish-snapshot: _require-version _check-gpg-env _check-maven-central-env  ## Publish a SNAPSHOT to Maven Central
	$(GPG_ENV) $(MAVEN_CENTRAL_ENV) ./gradlew -PoverrideVersion=$(VERSION)-SNAPSHOT publishToMavenCentral

publish-maven-central: _require-version _check-gpg-env _check-maven-central-env  ## Publish and release to Maven Central
	$(GPG_ENV) $(MAVEN_CENTRAL_ENV) ./gradlew publishAndReleaseToMavenCentral

# Gradle's documented upgrade procedure: the first run rewrites
# gradle-wrapper.properties using the *old* wrapper jar; the second run
# regenerates the wrapper itself with the new version.
upgrade-wrapper: _require-gradle-version  ## Upgrade the Gradle wrapper to the version in libs.versions.toml
	./gradlew wrapper --gradle-version=$(GRADLE_VERSION) --distribution-type=bin
	./gradlew wrapper --gradle-version=$(GRADLE_VERSION) --distribution-type=bin

_check-gpg-env:
	@if [ -z "$$GPG_SIGNING_KEY_ID" ]; then \
		echo "Error: GPG_SIGNING_KEY_ID is not set" >&2; exit 1; \
	fi
	@if ! gpg --list-secret-keys "$$GPG_SIGNING_KEY_ID" >/dev/null 2>&1; then \
		echo "Error: no GPG secret key found for GPG_SIGNING_KEY_ID=$$GPG_SIGNING_KEY_ID" >&2; exit 1; \
	fi
	@if [ -z "$$(security find-generic-password -a "gpg-signing" -s "gradle-signing-password" -w 2>/dev/null)" ]; then \
		echo "Error: keychain entry 'gradle-signing-password' (account 'gpg-signing') is missing or empty" >&2; exit 1; \
	fi

# Fails, naming the keychain entry and never its value, when either of Maven Central's credentials is missing or empty
_check-maven-central-env:
	@for entry in maven-central-username maven-central-password; do \
		if [ -z "$$(security find-generic-password -a 'maven-central' -s "$$entry" -w 2>/dev/null)" ]; then \
			echo "ERROR: keychain entry '$$entry' (account 'maven-central') is missing or empty; add it with: security add-generic-password -a maven-central -s $$entry -U -w" >&2; \
			exit 1; \
		fi; \
	done

_buildx:
	docker buildx use buildx 2>/dev/null || docker buildx create --use --name=buildx

_require-version:
	@[ -n "$(VERSION)" ] || { echo "ERROR: Could not determine project version from gradle.properties" >&2; exit 1; }

# Pre-release versions (any "-" suffix: -SNAPSHOT, -RC1, -M1, -beta...) are never released or pushed as :latest.
_require-final-version: _require-version
	@case "$(VERSION)" in *-*) \
		echo "ERROR: $(VERSION) is a pre-release; releases and :latest are for final versions" >&2; exit 1;; esac

_require-gradle-version:
	@[ -n "$(GRADLE_VERSION)" ] || { echo "ERROR: Could not determine gradle version from gradle/libs.versions.toml" >&2; exit 1; }
