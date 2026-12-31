# AGENTS.md

This file provides guidance to AI coding agents, such as Claude Code, when working with code in this repository.

## Project Overview

**srcref** is a Kotlin web service that generates dynamic GitHub permalinks using regex patterns. Instead of linking to
fixed line numbers that break when code changes, srcref uses regex to find the target lines dynamically. Live
at https://www.srcref.com.

## Build Commands

```bash
./gradlew build -x test        # Build without tests
./gradlew test                 # Run all tests (Kotest/JUnit5)
./gradlew check                # Full check including lint
./gradlew lintKotlin           # Lint only
./gradlew formatKotlin         # Auto-format code
./gradlew detekt               # Run detekt static analysis (also runs as part of `check`)
./gradlew :srcref-server:detektBaseline  # Regenerate detekt-baseline.xml from the server's current violations
./gradlew run                  # Run dev server (port 8080)
./gradlew buildFatJar          # Create fat JAR at srcref-server/build/libs/srcref-all.jar
./gradlew koverHtmlReport      # Run tests + generate HTML coverage report at build/reports/kover/html/
./gradlew koverXmlReport       # Run tests + generate XML coverage report (for CI tools)
./gradlew koverVerify          # Run tests + verify coverage rules
./gradlew dependencyUpdates    # Check for dependency updates
```

Run a single test class:

```bash
./gradlew test --tests "FileTests"
```

Run a single named test (Kotest string spec name):

```bash
./gradlew test --tests "FileTests.calcLineNumber top-down and bottom-up"
```

Makefile shortcuts: `make build`, `make tests`, `make ci` (run the CI workflows' build steps locally; see
Continuous Integration), `make run`, `make uber`, `make release`, `make release-check`, and `make release-promote` (see
Releasing),
`make log` (last `LOG_LINES`, default 200, of the Railway deployment log), `make restart` (restarts the Railway
deployment as it is), `make deploy` (redeploys on Railway with the latest image), `make served-version` (the version the
running app reports at `/version` on the service's Railway domain, plus the active deployment and image digest; all four
Railway targets need a one-time `railway link`),
`make docker-scan` (build the image locally as `srcref:local`, which isn't a Docker Hub tag, and list its CVEs with
Docker Scout),
`make kdocs`, `make coverage`, `make coverage-xml`, `make coverage-verify`,
`make coverage-packages` (per-package coverage summary via `scripts/coverage_packages.py`), `make lint`
(kotlinter + detekt), `make detekt-baseline`, `make zizmor` (audit GitHub Actions workflows and `dependabot.yml`
via `uvx zizmor`), `make advisories` (check what the modules ship against security advisories; see Continuous
Integration), `make publish-local`, `make publish-maven-central`, `make check-site`,
`make upgrade-site` (check for / apply website dependency updates), `make upgrade-wrapper`
(upgrade the Gradle wrapper to the `gradle-wrapper` version in `libs.versions.toml`). Run `make help` to list
all annotated targets with descriptions; it is also the default `make` target.

`make versions` runs `./gradlew dependencyUpdates` and lists only the dependencies with newer versions (and any it
could not check), via the `outputFormatter` on `DependencyUpdatesTask` in `build.gradle.kts`. `make versions-all`
passes `--output-formatter=plain` for the plugin's full report, which also lists every up-to-date dependency.

## Architecture

The build has two modules, both in the package `com.pambrose.srcref`:

- **`srcref-core/`** — the library, published to Maven Central as `com.pambrose:srcref`: `Api.srcrefUrl()` and the code
  that builds srcref URLs. Its only dependency is the Kotlin standard library; keep it that way, since anything added
  reaches everyone who uses the library.
- **`srcref-server/`** — the server, which uses the library and ships as the Docker image and the fat JAR. It isn't
  published to Maven Central.

The root project has no code: its `build.gradle.kts` sets the plugins' versions, merges the modules' coverage, and
reports dependency updates and security advisories.

Moving or renaming a source file breaks every srcref URL that points at it. This repository's own are in the docs
examples (`srcref-server/src/test/kotlin/website/`), `README.md`, `llms.txt`, `website/srcref/docs/getting-started.md`,
and the server's `pages/Edit.kt` and `pages/What.kt`; update them with the file.

The server also uses the library's `QueryParams` and `SrcrefUrls`, which have to be public for that.
`@InternalSrcrefApi` marks them as not part of the API: using one without opting in is a compile error. The server's
build opts in.

**Entry point**: `Main.kt` — `object Main` with `@JvmStatic fun main()`. Starts a Ktor CIO embedded server, installs
metrics and the embedded Prometheus Proxy agent (`configureMetrics()`), middleware (CallLogging, DefaultHeaders,
StatusPages, Compression, AutoHeadResponse), then calls `configureRoutes()`.

**Request flow** (e.g., `GET /github?account=X&repo=Y&...`):

1. `Routes.kt`: `readQueryParams()` builds a `Map<String, String?>` from all 12 `QueryParams` enum entries
2. `Urls.kt`: `githubRangeUrl()` validates params, constructs the raw GitHub URL
3. `ContentCache.kt`: `fetchContent()` fetches file content with ETag-based caching (304 support, LRU eviction);
   any other HTTP error status fails the fetch (a 404 as "File not found")
4. `Urls.kt`: `calcLineNumber()` searches file lines by regex — supports occurrence selection (Nth match),
   top-down/bottom-up direction, and line offset. Has a 5-second regex timeout per search.
5. Builds `https://github.com/{account}/{repo}/blob/{branch}/{path}#L{begin}[-L{end}]` and 302-redirects the browser
6. On any error: redirects to `/problem?msg=<encoded>&<params>` instead

The library, in `srcref-core/src/main/kotlin/com/pambrose/srcref/`:

- **Api.kt** — Public `Api.srcrefUrl()` function for programmatic use.
- **QueryParams.kt** — Enum defining all 12 URL query parameters with defaults and validation. Begin params (`bregex`,
  `boccur`, `boffset`, `btopd`) are required; end params (`eregex`, `eoccur`, `eoffset`, `etopd`) are optional.
- **SrcrefUrls.kt** — Builds srcref URLs and query strings: `srcrefToGithubUrl()` and `toQueryParams()`.
- **InternalSrcrefApi.kt** — The opt-in annotation for what the server shares.

The server, in `srcref-server/src/main/kotlin/com/pambrose/srcref/`:

- **Urls.kt** — Core logic. `calcLineNumber()` is the key algorithm; `githubRangeUrl()` orchestrates the full flow.
- **ContentCache.kt** — ETag-based HTTP cache using `ConcurrentHashMap`. Background daemon thread evicts LRU entries
  every 5 min when size exceeds `MAX_CACHE_SIZE`. HTTP client has retry logic (3 retries, exponential backoff).
- **Routes.kt** — HTTP route definitions. Maps endpoints to handlers.
- **PrometheusAgent.kt** — Installs `MicrometerMetrics`, registers `SrcrefMetrics`, embeds `PrometheusProxyAgent`
  (`com.pambrose:prometheus-proxy-ktor`) serving `/srcref_metrics` and `/srcref_agent_metrics` in-process from env
  vars via `fromEnvironment()`, and defines the `/health/agent` status route.
- **SrcrefMetrics.kt** — Custom Micrometer metrics for permalink resolutions, regex matching, GitHub fetches, and
  `ContentCache` gauges/evictions.
- **Endpoints.kt** — Enum mapping endpoint names to lowercase paths.
- **pages/** — HTML pages using kotlinx.html DSL. `PageTemplate.kt` is the base template; `Edit.kt` (main form),
  `Error.kt`, `Version.kt`, `What.kt`, `Cache.kt` are individual pages. `Common.kt` has shared constants/utilities.

## Key Endpoints

| Path           | Purpose                               |
|----------------|---------------------------------------|
| `/edit`        | Main form UI                          |
| `/github`      | Redirect to computed GitHub permalink |
| `/github?edit` | Edit an existing srcref URL           |
| `/problem`     | Error display with message            |
| `/ping`         | Health check (`pong`)                                    |
| `/health/agent` | Live Prometheus Proxy agent connection status (always 200) |
| `/what`         | About srcref                                             |
| `/cache`       | Cache status table                    |
| `/version`     | Version and build info                |
| `/threaddump`  | JVM thread dump (Dropwizard)          |

## Testing

Tests use Kotest `StringSpec` with JUnit5 runner. The library's are in `srcref-core/src/test/kotlin/`:

- **ApiTest.kt** — `Api.srcrefUrl()`: default/custom params, HTML escaping, URL encoding
- **QueryParamsTest.kt** — Enum entries, `defaultIfNull()`, `defaultIfBlank()`, `required()` validation
- **SrcrefUrlsTest.kt** — `toQueryParams()`, `srcrefToGithubUrl()`, and that HTML escaping matches Commons Text

The server's are in `srcref-server/src/test/kotlin/`:

- **FileTests.kt** — `calcLineNumber()`: top-down/bottom-up, offsets, invalid regex, occurrence out of range
- **UrlsTest.kt** — `toInt()`, `githubRangeUrl()` with edge cases
- **ContentCacheTest.kt** — Cache CRUD, `markReferenced()`, `sortedByLastReferenced()`, volatile visibility
- **RoutesIntegrationTest.kt** — Full HTTP integration tests using `ktor-server-test-host`
- **PrometheusProxyIntegrationTest.kt** — End-to-end integration test with an in-process Prometheus Proxy scraping
  `/srcref_metrics` and `/srcref_agent_metrics` and verifying `/health/agent`
- **SrcrefMetricsTest.kt** — Unit tests for custom srcref metrics, cache evictions, and agent helpers
- **BugFixTests.kt** — Regression tests: ETag edge cases, daemon thread, robots.txt, occurrence validation
- **BranchWorkflowTest.kt** — Pins the branch model (see Branches): the workflows' branches, Dependabot's target, the
  Base Branch check, the checks a release waits for, the question its review asks, the docs site's deploy, and the
  release's fast-forward of `master`
- **EndpointsTest.kt**, **CommonTest.kt**, **MainTest.kt** — Unit tests for utilities

A `--tests` filter applies to both modules, so one that matches nothing passes rather than failing the build.

Coverage is reported to Codecov via Kover; the root project's reports cover both modules. The Tests workflow's
`coverage` job uploads the report with the run's OIDC token (`use_oidc`), so no Codecov token is stored. Codecov
behavior is configured in `codecov.yml`: project status uses `auto` target with a 0.5% threshold; patch status targets
70% but is informational (won't gate PRs); generated `BuildConfig.kt` is ignored.

Test log output is quieted by `srcref-server/src/test/resources/logback-test.xml`, which sets the `io.ktor` logger to
`WARN` and `io.prometheus.proxy.ProxyUtils` / `io.prometheus.agent` to `ERROR` so test-host startup, `CallLogging`
request logs, and integration-test proxy polling don't clutter test runs.

The test task drops every `PROMETHEUS_*` environment variable and `PROXY_HOSTNAME` (`srcref-server/build.gradle.kts`), so a shell
configured for a proxy can't start the embedded agent in `testApplication { module() }` or change the defaults the
tests assert.

## Code Style

- Kotlinter (ktlint) for linting/formatting. Run `./gradlew formatKotlin` before committing.
- Detekt for static analysis (code smells, complexity, potential bugs). Config in `config/detekt/detekt.yml`;
  pre-existing violations are snapshotted in `config/detekt/detekt-baseline.xml`. Both run as part of
  `./gradlew check`. After intentional new violations or fixes, regenerate the baseline with
  `./gradlew :srcref-server:detektBaseline`. The library has no baseline.
- Disabled ktlint rules (via `.editorconfig`): `no-wildcard-imports`, `string-template-indent`, `indent`,
  `chain-method-continuation`, `import-ordering`.
- 120 char line length, 2-space indentation, UTF-8, LF line endings.
- `.gitattributes` normalizes line endings on commit (`* text=auto`), pins `gradlew` to LF (CRLF breaks it on
  Linux, including CI) and `*.bat` to CRLF, and marks `website/uv.lock` generated / `website/srcref/docs/**`
  as documentation for GitHub language stats.

## Branches

Pull requests go to `develop`, never `master`: open them with `gh pr create --base develop`, since GitHub offers
`master`, the default branch, as the base. Branch from, plan against, and rebase onto `origin/develop`, and squash-merge
into it. `master` holds the last release: GitHub shows visitors its README, the docs site deploys from it, and the
weekly image scan reads it. Only `make release` moves it, fast-forwarding it to the release commit on `develop` (`make
release-promote`, never forced), so never squash, merge, or rebase `develop` into it, which would leave the two
histories apart. The `Base Branch` workflow fails a pull request into `master` from any branch but a `hotfix/` one, and
`master`'s branch protection requires it. Both branches' protection requires the `test` check, strictly, so a pull
request goes behind when its base moves. `develop`'s protection binds admins too, so a change reaches it only through a
pull request whose `test` check passed, and `gh pr merge --admin` can't skip that. `master`'s doesn't bind admins,
since `make release-promote` pushes the release to it directly.

Dependabot's version updates go to `develop` (`target-branch`), but its security updates always open against `master`,
whatever the config says: retarget each with `gh pr edit <number> --base develop`. A fix the last release can't wait for
goes to `master` from a `hotfix/` branch (see Hotfixes). `BranchWorkflowTest` pins the workflows' branches, Dependabot's
target, the Base Branch check, and the release's fast-forward.

## Version Management

Version is defined in `gradle.properties` (`version=2.5.1`). The Makefile `VERSION` is derived automatically from
`gradle.properties`. The following must still be updated manually when changing the version:

- `README.md` (Maven/Gradle dependency snippets and Kotlin version badge)
- `website/srcref/docs/api.md` (dependency snippets)
- `website/srcref/docs/getting-started.md` (dependency snippets)
- `CHANGELOG.md` and `RELEASE_NOTES.md` (new version section)

`make release-check` fails unless each of the first three files mentions the new version. That list is
`RELEASE_VERSION_FILES` in the `Makefile`; keep the two in step.

The build is reproducible: pass `-PreleaseDate=MM/dd/yyyy` and `-PbuildTime=<epoch-ms>` to override the values
embedded in `BuildConfig`. Without overrides they default to "now".

`llms.txt` exists in two identical copies with no build step or script to sync them: the repo-root copy, and
`srcref-server/src/main/resources/public/llms.txt`, which Ktor serves at <https://www.srcref.com/llms.txt> via
`staticResources`. Edit both together. Neither mentions the version, so a version bump alone does not touch them.

## Dependencies

Managed via `gradle/libs.versions.toml`. Key frameworks: Ktor (HTTP server/client), kotlinx.html (HTML DSL), Kotest (
testing), Micrometer + `prometheus-proxy-ktor` (metrics & embedded Prometheus Proxy agent), Dropwizard Metrics (JVM
thread dump), kotlin-logging + Logback, Dokka (KDoc generation). JVM toolchain: Java 17
(`jvm` in `libs.versions.toml`), so the code and the published library target 17. The library's tests run on 17 too. The
server's run on Java 25 (`jre`), the Java the Docker image runs; Gradle downloads that JDK through the foojay toolchain
resolver if it isn't installed. The server's test JVM, like the image's, gets `--enable-native-access=ALL-UNNAMED` and
`--sun-misc-unsafe-memory-access=allow` so Jansi's native library and Netty's gRPC transport run without warnings on
Java 25.

Build metadata (VERSION, RELEASE_DATE, BUILD_TIME) is generated at compile time by the `buildconfig` Gradle plugin into
a `BuildConfig` class.

## Publishing

The library, `srcref-core/`, is published to Maven Central as `com.pambrose:srcref` via the vanniktech maven-publish
plugin (`com.vanniktech.maven.publish`), configured in `srcref-core/build.gradle.kts`. The server isn't published.
Dokka generates the javadoc jar from KDoc comments. Signing uses in-memory GPG keys via `signingInMemoryKey`,
`signingInMemoryKeyId`, and `signingInMemoryKeyPassword` Gradle properties.

The Maven Central targets (`publish-maven-central`, `publish-snapshot`) pass two sets of credentials to Gradle as
`ORG_GRADLE_PROJECT_*` environment variables, for that one command only:

- **Signing** (`GPG_ENV`): the secret key of `GPG_SIGNING_KEY_ID` (an environment variable), exported with
  `gpg --armor`, and its passphrase from the macOS keychain entry `gradle-signing-password` (account `gpg-signing`).
- **Maven Central** (`MAVEN_CENTRAL_ENV`): a user token's name and password from central.sonatype.com, from the
  keychain entries `maven-central-username` and `maven-central-password` (account `maven-central`). They become the
  vanniktech plugin's `mavenCentralUsername` and `mavenCentralPassword`. Keep them out of
  `~/.gradle/gradle.properties`, which every Gradle build on the machine can read. Every repository that publishes
  this way shares these entries. Add each one once; `-w` with no value makes `security` prompt for it, which keeps
  the secret out of shell history:

  ```bash
  security add-generic-password -a maven-central -s maven-central-username -U -w
  security add-generic-password -a maven-central -s maven-central-password -U -w
  ```

Before running Gradle, the `_check-gpg-env` and `_check-maven-central-env` preflight targets fail if any of these is
missing or empty. The error names the missing keychain entry, not its value.

- `make publish-local` — publish to `~/.m2/repository` for local testing. Note: this build only resolves from
  `mavenCentral()` (see `settings.gradle.kts`); to consume locally-published artifacts, add `mavenLocal()` to the
  consuming build's repositories. Needs no credentials.
- `make publish-maven-central` — publish and release to Maven Central (`make release` runs it as its last step).
- `make publish-snapshot` — publish `VERSION-SNAPSHOT` to Maven Central.
- `make kdocs` — generate the library's KDoc HTML documentation to `srcref-core/build/dokka/html/`.

## Releasing

Bump the version and update the files listed under Version Management, merge to `develop`, and let CI finish. Then
`make release`, run from a clean, up-to-date `develop` checkout, first runs `make release-check`, which publishes
nothing and fails unless:

- the working tree is clean, on `develop` (`RELEASE_BRANCH`), and matches `origin/develop`;
- `origin/master` is an ancestor of HEAD, so `master` can fast-forward to the release;
- every GitHub check run for HEAD has passed, except `published-image-scan`, which scans the last release, and every
  workflow run on HEAD has finished, since one that's still waiting lists no checks;
- `CHANGELOG.md` has a `[VERSION]` section, `RELEASE_NOTES.md` a `[vVERSION]` one, and every file in
  `RELEASE_VERSION_FILES` mentions the version;
- the version has no pre-release (`-…`) suffix, its tag (if one exists) points at HEAD, and it isn't already on
  Docker Hub or Maven Central;
- the GPG signing setup and the Maven Central credentials `publish-maven-central` needs are in place
  (`_check-gpg-env`, `_check-maven-central-env`), and Docker is running.

Before any of the release's code runs on your machine, it lists every commit since the last release with its pull
request, who opened that, and who merged it, names the build files they change (`RELEASE_REVIEW_PATHS` in the
`Makefile`), and asks whether you recognize all of it. A `!` marks a commit you didn't merge through a pull request, so
read that one first; after a hotfix, the merge of `master` made on the `merge-master-into-develop` branch has one too.
The review comes first because `make advisories` is the first step to run that code, `make publish-maven-central` runs
it again with your signing key and Maven Central login in its environment, and CI passing doesn't say who wrote it. The
last release is the latest version on Maven Central, which no GitHub token can change, rather than the nearest tag,
which anyone who can push could plant after their commits; the review fails unless that version's tag is in HEAD's
history, or if the commits GitHub lists aren't the ones git has. The repository's `Release tags` ruleset stops anyone,
admins included, from moving or deleting a tag on GitHub, though creating one, as `gh release create` does, is allowed.
The review shows control and format characters (escape sequences, bidi overrides, zero-width characters) as visible
codes, so nothing in a title or a file's name can hide or reorder lines on the terminal. It runs from the release's own
`Makefile`, which make runs as soon as you start it, so it can't vouch for that file: before `make release`, read `git
diff <last release> origin/develop -- Makefile`, which runs nothing. It then runs `make advisories`, `make tests`, and
`make docker-prebuild` (every image platform, built but not pushed), and asks again before publishing, refusing if HEAD
moved or the working tree changed during those steps. After a `y` it runs `make docker-push`, `make docker-verify` (both
platforms present, `:latest` matches `:VERSION`), `make publish-maven-central`, and `make release-promote`, which
fast-forwards `master` to the release, and so deploys the docs site. Docker Hub goes first because its tags can be
overwritten while a Maven Central release can't be removed, and because a pushed tag shows on Docker Hub at once
(repo1.maven.org can take a while to list a release), so the Docker Hub check is what stops an accidental second run.
`master` moves last, since the docs site tells readers to install the version. It ends by printing the manual steps: the
GitHub release, then `make deploy`, which runs `railway redeploy --from-source` (a plain `railway redeploy` reruns the
image already deployed), then `make served-version` once the new deployment is up, to confirm it reports the new
version.

Run `make release-check` on its own to see what's still missing. If a release stops partway, finish it with the
remaining targets, `release-promote` last, since `release-check` refuses a version that is already on Docker Hub.

### Hotfixes

A fix the last release can't wait for goes to `master`, since `develop` holds work that isn't released:

1. Branch from `master` (`git switch --no-track -c hotfix/<name> origin/master`) and open the pull request with
   `gh pr create --base master`. A docs fix is live once it merges, since the docs site deploys from `master`.
2. For a patch release, make the version bump on the hotfix branch too, and once it's merged, run
   `make release RELEASE_BRANCH=master` from an up-to-date `master` checkout. `make release-promote` then has nothing to
   push.
3. Merge `master` into `develop`, through a branch of `develop`:

   ```bash
   git fetch origin
   git switch --no-track -c merge-master-into-develop origin/develop
   git merge --no-ff origin/master
   git push -u origin merge-master-into-develop
   gh pr create --base develop
   ```

   Once its checks pass, merge it with a merge commit, never a squash: `gh pr merge <number> --merge`. `develop` then
   holds everything `master` does, so the next release can fast-forward `master` again; `make release-check` fails one
   that couldn't. Don't open that pull request from `master` itself: it's behind `develop`, so it can't merge, and
   updating its branch would merge `develop` into `master`.

## License

Apache License 2.0. See `LICENSE.txt`.

## Environment Variables

| Variable                        | Default               | Purpose                                                                     |
|---------------------------------|-----------------------|-----------------------------------------------------------------------------|
| `PORT`                          | 8080                  | HTTP server port                                                            |
| `PREFIX`                        | http://localhost:8080 | URL prefix for generated links; production sets `https://www.srcref.com`    |
| `DEFAULT_BRANCH`                | master                | Default GitHub branch                                                       |
| `MAX_CACHE_SIZE`                | 2048                  | Max cached file entries                                                     |
| `MAX_LENGTH`                    | 5MB                   | Max file size to process                                                    |
| `PROMETHEUS_PROXY`              | _(unset)_             | Prometheus Proxy agent endpoint (`host[:port]`, default 50051); off unset   |
| `PROMETHEUS_AGENT_TOKEN`        | _(unset)_             | Auth token for the embedded Prometheus Proxy agent                          |
| `PROMETHEUS_PROXY_CERT`         | _(unset)_             | Proxy TLS CA/server cert (PEM or base64)                                    |
| `PROMETHEUS_PROXY_AUTHORITY`    | prometheus-proxy      | Expected TLS authority/hostname when `PROMETHEUS_PROXY_CERT` is set         |
| `PROMETHEUS_METRICS_PATH`       | srcref_metrics        | Proxy path serving srcref, Ktor HTTP, and JVM metrics                       |
| `PROMETHEUS_AGENT_METRICS_PATH` | srcref_agent_metrics  | Proxy path serving the embedded agent's own metrics                         |

## Deployment

Multi-arch (amd64/arm64) Docker images are pushed by `make release` (see Releasing); `make build-docker` builds a
local single-arch image. Image runs on the Eclipse Temurin 25 JRE Alpine base image (`eclipse-temurin:25-jre-alpine`),
pinned by digest; its Java version must match `jre` in `libs.versions.toml`. Deployment itself is manual — no workflow
publishes the Docker image or deploys the app.

The Dockerfile runs `apk upgrade` on the base image, so Alpine's security fixes reach the image before Temurin rebuilds
the tag; the Alpine packages therefore follow the build date rather than the digest. `make docker-prebuild` builds with
`--no-cache` so that a release gets that day's packages, not a layer the local builder kept from an earlier build;
`make docker-push` leaves the flag out, so it ships the layers `docker-prebuild` just made.

## Continuous Integration

Seven GitHub Actions workflows in `.github/workflows/`:

| Workflow                            | Triggers                                                                  | What it does                                                                        |
|-------------------------------------|---------------------------------------------------------------------------|-------------------------------------------------------------------------------------|
| `tests.yml` (Tests)                 | Push to `develop`/`master`, any pull request, `workflow_dispatch`         | Runs `./gradlew check koverXmlReport`, uploads coverage to Codecov                  |
| `docs.yml` (Documentation)          | Push to `develop`/`master`, any pull request, `workflow_dispatch`         | Builds Dokka KDoc + the Zensical site; on `master`, deploys both to GitHub Pages    |
| `base-branch.yml` (Base Branch)     | Pull request into `develop`/`master`                                      | Fails a PR into `master` that isn't from a `hotfix/` branch (see Branches)          |
| `zizmor.yml` (zizmor)               | Push to `develop`/`master`, any pull request, `workflow_dispatch`         | Audits workflows and `dependabot.yml` with zizmor, uploads to code scanning         |
| `security.yml` (Security)           | Push to `develop`/`master`, any pull request, weekly, `workflow_dispatch` | Trivy scans the new and published images; checks the Java version; CodeQL (off)     |
| `advisories.yml` (Advisories)       | Weekly, `workflow_dispatch`                                               | Runs `make advisories` on what the modules ship                                     |
| `cache-cleanup.yml` (Cache Cleanup) | Weekly, after Security; `workflow_dispatch`                               | Deletes `develop`'s and `master`'s old Trivy database caches and closed PRs' caches |

All run on `ubuntu-latest`. Tests, Documentation, Security, and Advisories use Temurin JDK 17 and
`gradle/actions/setup-gradle`; the test task itself runs on the JDK 25 toolchain, which Gradle downloads through foojay
(see Dependencies). `docs.yml` copies `srcref-core/build/dokka/html` into `website/srcref/site/api-docs` so the
library's KDoc is published under `/api-docs/`. Its `build` job runs on pull requests and both branches, and its
`deploy` job on `master` alone, so the live site describes the last release. Deploys run one at a time, and each fails
unless `master` is still at the commit it built, so re-running an old run can't put an older site live; `gh workflow run
docs.yml --ref master` deploys the current one. The build fails on a dead link or anchor (`strict` in `zensical.toml`)
and on an included example that has moved (`check_paths`).

The `setup-gradle` steps of Tests, Security, and Advisories save Gradle's cache on `develop` and `master` and only read
it on PRs; left to its default each would save on `master` alone, and PRs to `develop` would restore a cache as old as
the last release. `docs.yml` uses no cache, since it publishes what it builds and those jobs' code could have changed
what it restored. The site's theme override, `website/srcref/overrides/main.html` (set as `custom_dir` in
`zensical.toml`), extends `base.html` to add the Context7 chat widget (`data-library="/pambrose/srcref"`) to every page.

The Security workflow's `image-scan` job builds the fat JAR and the image, then runs `aquasecurity/trivy-action` on
`srcref:scan`, failing on a HIGH or CRITICAL vulnerability that has a fix, in either an Alpine package or one of the
server's libraries. `srcref:scan` is the image plus a layer of those libraries as separate JARs (`installDist`), since
Trivy can't name most of them inside the fat JAR. The job runs weekly as well as on changes, since a newly published CVE
can affect code that hasn't changed; a schedule runs on the default branch, so that one scans `master`. On `develop` and
`master` it also writes the HIGH and CRITICAL findings, unfixed ones included, as SARIF, which the `image-scan-upload`
job uploads to code scanning; PRs and manual runs on other branches only print the table. `image-scan` builds the
branch's code, so it holds no token that writes anything, and `image-scan-upload`, which holds `security-events: write`,
runs none of that code.

Two more jobs cover what that scan can't see. `java-version` fails when the `Dockerfile`'s base image tag has moved to
another Java version than the digest it pins, since Trivy doesn't recognize Temurin's JRE; pin the digest its error
names rather than wait out Dependabot's cooldown. `published-image-scan` runs weekly and on manual runs, and scans
`pambrose/srcref:latest`, the image people run: `image-scan` builds a new one, whose `apk upgrade` has just installed
every fix. If it fails, cut a release.

`make advisories` runs the `com.pambrose.advisories` Gradle plugin, which the root project applies. It checks the
libraries each module ships, those they pull in included, against GitHub's advisory database and the advisories in each
library's own repository, which the database, and so Dependabot and Trivy, can lack. It fails when one applies, except
for a low or medium one with no fixed version, which it only lists, and it needs `gh` logged in. `make release` runs it
after the review of what changed, and `advisories.yml` runs it weekly on `master`; to check `develop`, use `gh workflow
run advisories.yml --ref develop`. No PR or push runs it, since a new advisory would fail them all. Raise a library that
another one brings in with a platform in `srcref-server/build.gradle.kts`, as Jackson's is; the root project's
`advisories { }` block can `ignore("<advisory ID>", "<reason>")` one that doesn't apply, or name the `repository` of a
library the plugin doesn't know.

The `codeql` job compiles with Gradle's caches and daemon off and the Kotlin compiler in-process, so CodeQL sees every
source file; it is skipped on fork and Dependabot PRs. The `codeql` job is currently turned off (`if: false && …`)
because CodeQL supports only Kotlin below 2.4.30 so far and fails the compile on Kotlin 2.5. Turn it back on, by
removing the `false &&`, once a codeql-action bump brings a CodeQL bundle that supports Kotlin 2.5, and split its upload
into its own job as `image-scan`'s is (its comment says how), since it compiles the branch's code while holding
`security-events: write`. Because `make release-check` requires every check run on HEAD but `published-image-scan` to
pass, a failing scan blocks a release until it is fixed. The weekly run doesn't scan `develop`, so if its last push is
more than a few days old, scan it again before a release: `gh workflow run security.yml --ref develop`. `make
docker-scan` is the local check: it builds the same image as `srcref:local` and scans it with Docker Scout rather than
Trivy, so the two can report different results. trivy-action caches about 1 GB of vulnerability database under a new
`cache-trivy-YYYY-MM-DD` key each day it scans, and a PR that scans saves its own copy under its PR ref, where only that
PR can read it. Each Monday, after the Security run, `cache-cleanup.yml` deletes every Trivy database but the newest on
each of `develop` and `master`, and every cache (Trivy and Gradle) of a closed PR, so they don't push the branches'
Gradle caches out of GitHub's 10 GB limit.

`make ci` runs the build steps of the Tests, Documentation, and zizmor workflows locally, one after another, on the
working tree (uncommitted changes included): `./gradlew --rerun-tasks check koverXmlReport`, the Dokka + Zensical site
build with the KDoc copied in, and `make zizmor`. It skips the Codecov upload and the Pages deploy, and does not run the
Security workflow. Both it and `docs.yml` build the site with the zensical version locked in `website/uv.lock`
(`uv run`), so a Dependabot `uv` update changes the CI build too. It differs from CI in one way: a zizmor finding fails
`make ci`, where the workflow only uploads it.

The zizmor workflow uses `zizmorcore/zizmor-action` in its default Advanced Security mode: findings are uploaded as
SARIF and appear in the repository's Security tab and as PR annotations, rather than failing the zizmor job itself.
Run `make zizmor` locally before pushing workflow changes. The local run is offline-only unless `GH_TOKEN` is set,
while CI also runs zizmor's online audits (e.g. impostor commits, known-vulnerable actions).

Workflow conventions that keep zizmor clean:

- Pin every action to a full commit SHA with a trailing `# vX.Y.Z` comment; Dependabot updates both.
- Set `persist-credentials: false` on `actions/checkout`.
- Declare an explicit `permissions:` block (least privilege) in every workflow.

Fix the version of what an action downloads, too, or CI changes without a commit. `docs.yml` uses the newest uv its
`setup-uv` release knows (`latest-known`), which Dependabot moves along with the action. The Codecov CLI's version in
`tests.yml` has to be bumped by hand.

Two repository settings back these up. Actions requires every action to be pinned to a full commit SHA, so a run that
uses one by tag fails. The default `GITHUB_TOKEN` is read-only and can't approve pull requests, so a workflow without a
`permissions:` block can only read. A job that runs the branch's code (Gradle, the tests) holds no secret and no write
or `id-token` permission: an upload that needs one goes in a separate job, which downloads the first job's artifact and
runs nothing from the branch (`coverage` in `tests.yml`, `image-scan-upload` in `security.yml`). That stops a build
dependency, or a branch pushed with a token that can't change workflows, from using it. The second job doesn't trust the
artifact either: it never unpacks it over the checkout's root, where it could replace `.git`, and `image-scan-upload`
checks that the report is Trivy's alone before uploading it.

Notes:

- Pushing a feature branch runs nothing on its own; Tests, Documentation, zizmor, Security, and Base Branch run on the
  branch only once it has an open PR.
- No workflow has path filters, so every push to `master`, a release's or a hotfix's, redeploys the docs site.
- A release commit is built twice: on `develop`, and again when `master` reaches it.
- Manually dispatching Documentation from any branch but `master` builds the site without deploying it. The
  `github-pages` environment accepts deploys from `master` only.

### Dependabot

`.github/dependabot.yml` opens weekly update PRs for four ecosystems: `gradle` (the version catalog), `github-actions`,
`uv` (`website/`), and `docker` (the `Dockerfile` base image). Gradle minor/patch bumps are grouped into one PR, with
majors opened individually; Actions and uv updates are each grouped into a single PR. Dependabot PRs trigger the Tests,
Documentation, zizmor, Security, and Base Branch workflows like any other PR, though Security skips its CodeQL job on
them.

- Every ecosystem targets `develop`. Security updates open against `master` regardless; retarget them (see Branches).
  Dependabot reads its config from `master`, so a change to it takes effect with the next release.
- Every ecosystem has a 7-day `cooldown`, so Dependabot only proposes releases at least a week old (zizmor's
  `dependabot-cooldown` audit requires this). Security updates are not delayed by the cooldown.
- The `gradle-wrapper` dependency is ignored: bump `gradle-wrapper` in `libs.versions.toml` and run
  `make upgrade-wrapper` instead, so the jar and `gradlew` scripts are regenerated along with the properties file.
- The base image is pinned as `eclipse-temurin:25-jre-alpine@sha256:…`, and Dependabot bumps the digest as the tag is
  rebuilt with Alpine and JRE fixes. Java majors are ignored: moving to a new one means changing the tag and `jre` in
  `libs.versions.toml` together.
- A Kotlin bump PR does not update the Kotlin version badge in `README.md`; fix that by hand.
