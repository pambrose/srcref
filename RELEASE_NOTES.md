# Release Notes

Full release notes for every published version, newest first. Mirrors https://github.com/pambrose/srcref/releases.

## [v2.5.1](https://github.com/pambrose/srcref/releases/tag/2.5.1) — 2026-12-31

## What's Changed

- Raise Jackson, which Prometheus Proxy brings into the server, from 2.23.0 to 2.23.1. It fixes four medium severity vulnerabilities: CVE-2026-142546, CVE-2026-142547, CVE-2026-142548, and CVE-2026-150521 ([#113](https://github.com/pambrose/srcref/pull/113))
- Build each release's Docker image with that day's Alpine packages. `make docker-prebuild` now runs the image's `apk upgrade` every time, where the local builder could reuse an older result: 2.4.2 shipped packages eight days old ([#109](https://github.com/pambrose/srcref/pull/109))
- Add `make advisories`, which checks the libraries that the library and the server ship against GitHub's advisory database and the advisories in each project's own repository, which the database can lack. `make release` runs it, and so does a new weekly Advisories workflow ([#113](https://github.com/pambrose/srcref/pull/113))
- Scan more in the Security workflow: every library in the server, where Trivy could name only 66 of 172 inside the fat JAR; the Java runtime, through a check that fails when a base image with another Java version is out; and, every week, the published `pambrose/srcref:latest` ([#110](https://github.com/pambrose/srcref/pull/110))
- Stop trusting the image scan's report in the job that uploads it: the job unpacks it outside the checkout and accepts only a single Trivy report. Upload coverage for Dependabot's pull requests, which Codecov had been refusing ([#109](https://github.com/pambrose/srcref/pull/109))
- Make `make release-check` wait for every workflow run on the commit. It could pass before a queued image scan had started ([#111](https://github.com/pambrose/srcref/pull/111))
- Make `make release`'s review quick to read. It lists the pull requests since the last release, with who opened and who merged each, marks any commit you didn't merge through one, and names the build files that changed, instead of showing the changes themselves. Its question follows at once, where git's pager used to hold it back ([#116](https://github.com/pambrose/srcref/pull/116), [#117](https://github.com/pambrose/srcref/pull/117))
- Build the documentation site on pull requests, and fail the build on a dead link or anchor, or an included example that has moved. The site's deploys run one at a time, each only if `master` is still at the commit it built, and re-running all of a run's jobs no longer fails ([#111](https://github.com/pambrose/srcref/pull/111), [#112](https://github.com/pambrose/srcref/pull/112))
- Fix the versions of uv and the Codecov CLI that CI downloads, and stop the image scan from fetching Trivy's databases twice ([#112](https://github.com/pambrose/srcref/pull/112))
- Rename the Makefile's Railway targets: `railway-redeploy` is now `deploy`, `railway-version` is `served-version`, and `railway-restart` is `restart` ([#115](https://github.com/pambrose/srcref/pull/115))
- Bump dependencies: common-utils 6.2.0 ([#114](https://github.com/pambrose/srcref/pull/114))
- Bump website tooling: zensical 0.1.8, zensical-ui 0.0.47, pymdown-extensions 14.1, markdown 3.11.5, pygments 2.21.1 ([#114](https://github.com/pambrose/srcref/pull/114))
- Bump GitHub Actions: setup-gradle v6.5.0, upload-pages-artifact v5.0.1, codeql-action v4.39.7 ([#108](https://github.com/pambrose/srcref/pull/108))

There are no public API or behavior changes in this release; no source code of the library or the server has changed since 2.5.0. The server gets security fixes in Jackson and current Alpine packages. The rest is CI, release tooling, and dependency maintenance.

### Upgrading

- **If you run the server,** move to the 2.5.1 image for the Jackson fixes. Nothing about its configuration changes.
- **If you use the library,** there is no need to upgrade: apart from its version, `com.pambrose:srcref` 2.5.1 is the same as 2.5.0.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.5.0...2.5.1

## [v2.5.0](https://github.com/pambrose/srcref/releases/tag/2.5.0) — 2026-12-21

## What's Changed

- Split the library from the server. `com.pambrose:srcref` on Maven Central is now only `Api.srcrefUrl()` and the code it needs, and its one dependency is the Kotlin standard library: 2 jars (1.9 MB), where 2.4.2 brought in 68 (19.9 MB). The server still ships as the Docker image and the fat JAR, but is no longer published to Maven Central ([#103](https://github.com/pambrose/srcref/pull/103))
- Move the source files: the library's are in `srcref-core/` and the server's in `srcref-server/`. srcref URLs and GitHub links to this repository's `src/...` files on `master` no longer work; links to a tag or a commit still do ([#103](https://github.com/pambrose/srcref/pull/103))
- Build the fat JAR, `srcref-all.jar`, in `srcref-server/build/libs/` instead of `build/libs/` ([#103](https://github.com/pambrose/srcref/pull/103))
- Limit the documentation site's API reference to the library ([#103](https://github.com/pambrose/srcref/pull/103))
- Add Prometheus metrics for permalink resolutions, regex searches, GitHub fetches, and the content cache, alongside Ktor's HTTP and the JVM's. An embedded [Prometheus Proxy](https://prometheus-proxy.com/) agent serves them in-process, so srcref opens no `/metrics` route or extra port. The agent stays off until `PROMETHEUS_PROXY` is set; `PROMETHEUS_AGENT_TOKEN`, `PROMETHEUS_PROXY_CERT`, `PROMETHEUS_PROXY_AUTHORITY`, `PROMETHEUS_METRICS_PATH`, and `PROMETHEUS_AGENT_METRICS_PATH` configure the rest ([#92](https://github.com/pambrose/srcref/pull/92), [#100](https://github.com/pambrose/srcref/pull/100))
- Add `GET /health/agent`, which reports the agent's status (`off`, `connecting`, or `connected to <proxy>`) and always answers 200, so a lost proxy never takes srcref out of a load balancer ([#92](https://github.com/pambrose/srcref/pull/92))
- Use Prometheus Proxy 4.11.0 for the agent. It brings in Netty 4.2.22.Final, which fixes CVE-2026-147423 (high), a denial of service in the HTTP/2 code that every gRPC connection uses, CVE-2026-147407 (high), and CVE-2026-147405 (medium). No srcref release shipped the affected versions ([#105](https://github.com/pambrose/srcref/pull/105))
- Report "File not found" when GitHub answers 404 for the file, and fail on any other HTTP error, instead of running the regex against GitHub's error page as if it were the file ([#100](https://github.com/pambrose/srcref/pull/100))
- Fix cache eviction, which could throw "Comparison method violates its general contract" and skip a whole eviction cycle when an entry was used while the entries were being sorted ([#100](https://github.com/pambrose/srcref/pull/100))
- Stop handling a request when its client disconnects, instead of treating the cancellation as an input error ([#100](https://github.com/pambrose/srcref/pull/100))
- Move the Docker base image to the `eclipse-temurin:25-jre-alpine` digest `69c2a26` ([#90](https://github.com/pambrose/srcref/pull/90)), and pass `--sun-misc-unsafe-memory-access=allow` to the image's `java`, so Netty, which the agent brings, uses `sun.misc.Unsafe` on Java 25 without a warning ([#92](https://github.com/pambrose/srcref/pull/92))
- Work on a `develop` branch: pull requests go there, and `master` holds the last release. `make release` is cut from `develop` and ends with the new `make release-promote`, which fast-forwards `master`; a Base Branch check fails a pull request into `master` that isn't from a `hotfix/` branch; and the documentation site deploys from `master` alone ([#101](https://github.com/pambrose/srcref/pull/101))
- Review the changes before a release runs them: `make release` lists every commit since the latest release on Maven Central, the files they changed, and the build files in full, with control and format characters shown as codes, and asks whether you recognize all of it before it runs any of the release's code. Build the documentation site in CI with the zensical version locked in `website/uv.lock` ([#104](https://github.com/pambrose/srcref/pull/104), [#106](https://github.com/pambrose/srcref/pull/106))
- Keep write tokens away from branch code in CI: the Security workflow's image scan no longer holds `security-events: write`, and a separate job, which runs none of the branch's code, uploads its findings; the Tests workflow's test job no longer gets the Codecov token, and a separate job uploads the coverage report with the run's OIDC token ([#106](https://github.com/pambrose/srcref/pull/106))
- Replace the `com.pambrose.kotlinter` and `com.pambrose.testing` convention plugins with their configuration in the Gradle build files ([#99](https://github.com/pambrose/srcref/pull/99))
- Fix the regex guide's "Match a Comment" example, which matched nothing, and the sample in `README.md` and `llms.txt`, which named a file that doesn't exist ([#103](https://github.com/pambrose/srcref/pull/103))
- Turn off the Security workflow's CodeQL job until CodeQL supports Kotlin 2.5 ([#96](https://github.com/pambrose/srcref/pull/96))
- Rename `CLAUDE.md` to `AGENTS.md` ([#97](https://github.com/pambrose/srcref/pull/97))
- Upgrade Gradle wrapper to 9.9.4 ([#97](https://github.com/pambrose/srcref/pull/97))
- Bump dependencies: Kotlin 2.5.0, Ktor 3.6.3, common-utils 6.1.0, Logback 1.6.10, Kotest 6.3.0 ([#94](https://github.com/pambrose/srcref/pull/94), [#97](https://github.com/pambrose/srcref/pull/97), [#99](https://github.com/pambrose/srcref/pull/99), [#104](https://github.com/pambrose/srcref/pull/104))
- Bump build plugins: kotlinter 6.0.0, detekt 2.0.0-alpha.8, Dokka 2.3.1 ([#97](https://github.com/pambrose/srcref/pull/97), [#99](https://github.com/pambrose/srcref/pull/99))
- Bump website tooling: zensical 0.1.7, zensical-ui 0.0.46, pymdown-extensions 14.0, pyyaml 6.0.5 ([#93](https://github.com/pambrose/srcref/pull/93), [#97](https://github.com/pambrose/srcref/pull/97), [#99](https://github.com/pambrose/srcref/pull/99))
- Bump GitHub Actions: codeql-action v4.39.6, zizmor-action v0.9.2 ([#91](https://github.com/pambrose/srcref/pull/91), [#98](https://github.com/pambrose/srcref/pull/98))

This release turns the library into a small download of its own, adds metrics to the server, and fixes two bugs: a mistyped path no longer searches GitHub's 404 page, and cache eviction no longer fails when the cache is in use. Metrics are opt-in, and without `PROMETHEUS_PROXY` srcref runs as before.

### Upgrading

- **If you use the library,** the dependency is still `com.pambrose:srcref`, still compiled for Java 17, and `Api.srcrefUrl()` takes the same arguments and returns the same URLs, with one exception: `escapeHtml4 = true` no longer turns accented and other non-ASCII letters in a custom `prefix` into HTML entities. If your code uses Ktor, or anything else that came along with srcref, declare that dependency yourself.
- **If you ran the server from the Maven Central artifact,** use the Docker image, or build the fat JAR with `./gradlew buildFatJar`.
- **If you link to this repository's source files on `master`,** add `srcref-core/` or `srcref-server/` to the front of the path.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.4.2...2.5.0

## [v2.4.2](https://github.com/pambrose/srcref/releases/tag/2.4.2) — 2026-11-29

## What's Changed

- Run `apk upgrade` on the Docker base image, so Alpine's security fixes reach the image before Temurin rebuilds the tag: as of this release that takes zlib 1.4-r0 (a CRITICAL fix), openssl 3.5.9-r1, libfontenc 1.1.10-r0 (whose HIGH CVE had started failing the Trivy scan), libexpat 2.11.0-r0, and libffi 3.8.2-r0 ([#85](https://github.com/pambrose/srcref/pull/85))
- Move the Docker base image to the `eclipse-temurin:25-jre-alpine` digest `e1898fd`, which carries the `libexpat` 2.10.0 fix, and drop the `libexpat` upgrade step ([#80](https://github.com/pambrose/srcref/pull/80))
- Add `make docker-scan`, which builds the image locally as `srcref:local` and lists its CVEs with Docker Scout, the fat JAR's libraries included ([#85](https://github.com/pambrose/srcref/pull/85))
- Add `make railway-version`, which reports the version the running app serves at `/version` on the service's Railway domain, with the active deployment and image digest ([#78](https://github.com/pambrose/srcref/pull/78)); `make release` now ends by suggesting it after `make railway-redeploy` ([#79](https://github.com/pambrose/srcref/pull/79))
- Read the Maven Central credentials from the macOS keychain (`maven-central-username` and `maven-central-password`, account `maven-central`) and pass them to the publishing commands only, instead of keeping them in `~/.gradle/gradle.properties`; the publishing targets fail, naming the missing keychain entry, when either is missing ([#82](https://github.com/pambrose/srcref/pull/82)), and so does `make release-check` ([#83](https://github.com/pambrose/srcref/pull/83))
- Upgrade Gradle wrapper to 9.9.3 ([#85](https://github.com/pambrose/srcref/pull/85), [#89](https://github.com/pambrose/srcref/pull/89))
- Bump dependencies: Ktor 3.6.2, common-utils 5.4.0, Kotest 6.2.7, Logback 1.6.8 ([#85](https://github.com/pambrose/srcref/pull/85), [#87](https://github.com/pambrose/srcref/pull/87), [#89](https://github.com/pambrose/srcref/pull/89))
- Bump build plugins: gradle-plugins 1.1.10 ([#87](https://github.com/pambrose/srcref/pull/87))
- Bump website tooling: zensical 0.1.4, zensical-ui 0.0.44, pymdown-extensions 13.1.2, markdown 3.11.4, pyyaml 6.0.4 ([#85](https://github.com/pambrose/srcref/pull/85), [#89](https://github.com/pambrose/srcref/pull/89))
- Bump GitHub Actions: setup-java v6.3.0, codeql-action v4.39.4, zizmor-action v0.8.1 ([#81](https://github.com/pambrose/srcref/pull/81), [#88](https://github.com/pambrose/srcref/pull/88))

There are no public API or behavior changes in this release; nothing under `src/` changed since 2.4.1. The library's only changes are its dependencies: Ktor 3.6.2, common-utils 5.4.0, and Logback 1.6.8. The Docker image now takes Alpine's security fixes at build time, which clears its CRITICAL and most of its HIGH findings; Docker Scout still reports a HIGH in musl, whose fix isn't in Alpine 3.24's repository yet, and the image picks it up on the first build after it is. The rest is release tooling and dependency maintenance.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.4.1...2.4.2

## [v2.4.1](https://github.com/pambrose/srcref/releases/tag/2.4.1) — 2026-11-10

## What's Changed

- Add a Security workflow that runs on pushes to `master`, pull requests, and weekly: Trivy scans the Docker image and fails on a HIGH or CRITICAL vulnerability that has a fix, in either the Temurin base layer or a library in the fat JAR, and CodeQL analyzes the Kotlin code; non-PR runs upload the findings to code scanning ([#75](https://github.com/pambrose/srcref/pull/75))
- Add a weekly Cache Cleanup workflow, run after Security, that deletes every Trivy vulnerability database cache on `master` but the newest, and every cache of a closed pull request, so they don't push `master`'s Gradle caches out of GitHub's 10 GB limit ([#75](https://github.com/pambrose/srcref/pull/75), [#76](https://github.com/pambrose/srcref/pull/76))
- Add the Context7 chat widget to every page of the documentation site, through a Zensical theme override, so readers can ask an AI assistant about srcref ([#77](https://github.com/pambrose/srcref/pull/77))
- Upgrade Gradle wrapper to 9.9.1 ([#77](https://github.com/pambrose/srcref/pull/77))
- Bump dependencies: kotlin-logging 8.0.7 ([#77](https://github.com/pambrose/srcref/pull/77))
- Bump build plugins: gradle-plugins 1.1.9, Dokka 2.3.0 ([#77](https://github.com/pambrose/srcref/pull/77))
- Bump website tooling: zensical 0.1.1, pymdown-extensions 13.0, markdown 3.11.3, click 8.5.1 ([#77](https://github.com/pambrose/srcref/pull/77))
- Document the Security and Cache Cleanup workflows in `CLAUDE.md` ([#75](https://github.com/pambrose/srcref/pull/75), [#76](https://github.com/pambrose/srcref/pull/76))

There are no public API or behavior changes in this release; nothing under `src/` changed since 2.4.0. The library's only change is its kotlin-logging dependency, now 8.0.7. The rest is CI security scanning, documentation-site, and build tooling maintenance. Since `make release-check` requires every check run on HEAD to pass, a failing Security scan now blocks a release until it is fixed.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.4.0...2.4.1

## [v2.4.0](https://github.com/pambrose/srcref/releases/tag/2.4.0) — 2026-11-04

## What's Changed

- Switch the Docker base image to `eclipse-temurin:25-jre-alpine`, pinned by digest, and upgrade its `libexpat` to 2.10.0-r0 for CVE fixes the base image doesn't include yet ([#71](https://github.com/pambrose/srcref/pull/71))
- Run the tests on Java 25, the Java the Docker image runs, while still compiling for Java 17; pass `--enable-native-access=ALL-UNNAMED` to the test JVM and to the image's `java` so Jansi loads its native library without a warning ([#71](https://github.com/pambrose/srcref/pull/71))
- Drop Heroku support: remove `Procfile`, `system.properties`, the `stage` and `purge` Makefile targets, and the Heroku deployment docs; `make build-all` now cleans and builds the fat JAR ([#71](https://github.com/pambrose/srcref/pull/71))
- Answer HEAD requests on every GET route by installing Ktor's `AutoHeadResponse`, instead of returning 405 ([#71](https://github.com/pambrose/srcref/pull/71))
- Track the Docker base image with Dependabot: digest updates with a 7-day cooldown, Java majors ignored ([#71](https://github.com/pambrose/srcref/pull/71))
- Add Railway Makefile targets: `make log` (the last lines of the deployment log), `make railway-restart`, and `make railway-redeploy` (redeploys the latest image from the service's source) ([#71](https://github.com/pambrose/srcref/pull/71))
- Remove the DigitalOcean `make deploy` and `make do-log` targets; `make release` now ends by pointing to `make railway-redeploy` ([#71](https://github.com/pambrose/srcref/pull/71))
- Correct the documented `PREFIX` default to `http://localhost:8080` ([#71](https://github.com/pambrose/srcref/pull/71))
- Link the documentation site from the README, and set the site's `site_url` to its GitHub Pages address so its canonical links and sitemap resolve ([#71](https://github.com/pambrose/srcref/pull/71))
- Bump dependencies: Ktor 3.6.1, common-utils 5.2.0 ([#71](https://github.com/pambrose/srcref/pull/71))
- Bump build plugins: ben-manes versions 0.67.0 ([#71](https://github.com/pambrose/srcref/pull/71))
- Bump website tooling: zensical 0.0.73 ([#72](https://github.com/pambrose/srcref/pull/72))
- Bump GitHub Actions: setup-python v7.1.0, zizmor-action v0.8.0 ([#70](https://github.com/pambrose/srcref/pull/70)), setup-gradle v6.4.1 ([#73](https://github.com/pambrose/srcref/pull/73))

The one behavior change is that HEAD requests are now answered on every GET route instead of returning 405. The Docker image moves to the Eclipse Temurin 25 JRE and the tests now run on Java 25, but the library is still compiled for Java 17, so Maven Central users can stay on Java 17. Heroku is no longer a supported deployment target.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.3.1...2.4.0

## [v2.3.1](https://github.com/pambrose/srcref/releases/tag/2.3.1) — 2026-10-25

## What's Changed

- Add `make release-check`, which publishes nothing and fails unless the checkout is a clean, up-to-date `master` whose GitHub CI checks have all passed, `CHANGELOG.md`, `RELEASE_NOTES.md`, and the dependency snippets mention the version, the version has no pre-release suffix, and it isn't already on Docker Hub or Maven Central ([#66](https://github.com/pambrose/srcref/pull/66))
- Rework `make release` to run `release-check`, the tests, and a build of every image platform, ask once (refusing if HEAD or the working tree changed in the meantime), then push to Docker Hub, verify the published image, and publish to Maven Central last ([#66](https://github.com/pambrose/srcref/pull/66))
- Add `docker-prebuild` (build every image platform without pushing) and `docker-verify` (check the pushed image has every platform and `:latest` matches the version) Makefile targets, refuse to push pre-release versions, and list the arm64 platform as `linux/arm64`, the form buildx records in the image index ([#66](https://github.com/pambrose/srcref/pull/66))
- Make `make versions` list only the dependencies with newer versions, and any it could not check, via an `outputFormatter` on `dependencyUpdates`; add `make versions-all` for the plugin's full report ([#66](https://github.com/pambrose/srcref/pull/66))
- Treat an empty keychain signing password as missing in the GPG preflight check ([#66](https://github.com/pambrose/srcref/pull/66))
- Add a `make ci` target that runs the build steps of the Tests, Documentation, and zizmor workflows locally, without the Codecov upload or the Pages deploy
- Upgrade Gradle wrapper to 9.8.2
- Bump dependencies: Kotest 6.2.6 ([#66](https://github.com/pambrose/srcref/pull/66)), Logback 1.6.6
- Bump build plugins: ben-manes versions 0.66.0 ([#67](https://github.com/pambrose/srcref/pull/67)), gradle-plugins 1.1.8
- Bump website tooling: zensical 0.0.72, pymdown-extensions 12.3, markdown 3.11.2 ([#65](https://github.com/pambrose/srcref/pull/65), [#66](https://github.com/pambrose/srcref/pull/66))
- Bump GitHub Actions: setup-java v6.1.0, zizmor-action v0.7.1 ([#68](https://github.com/pambrose/srcref/pull/68))
- Document the release flow in `CLAUDE.md`, and point the deployment docs at `make build-docker` for building a local image ([#66](https://github.com/pambrose/srcref/pull/66))

There are no public API or behavior changes in this release; nothing under `src/` changed since 2.3.0. The work is release tooling, dependency, CI, and documentation maintenance.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.3.0...2.3.1

## [v2.3.0](https://github.com/pambrose/srcref/releases/tag/2.3.0) — 2026-10-08

## What's Changed

- Simplify `toQueryParams()` and `hasValues()` and drop a redundant self-import in `Urls.kt`, with no behavior change ([#64](https://github.com/pambrose/srcref/pull/64))
- Call Ktor's suspending `resolvedConnectors()`, `startSuspend()`, and `stopSuspend()` directly in `FetchContentTest` instead of blocking with `runBlocking` and the blocking `start()`/`stop()` ([#64](https://github.com/pambrose/srcref/pull/64))
- Upgrade Gradle wrapper to 9.8.1, regenerating `gradle-wrapper.jar` and `gradlew.bat` ([#57](https://github.com/pambrose/srcref/pull/57), [#58](https://github.com/pambrose/srcref/pull/58), [#59](https://github.com/pambrose/srcref/pull/59), [#63](https://github.com/pambrose/srcref/pull/63))
- Bump dependencies: Kotlin 2.4.21, Ktor 3.6.0, Kotest 6.2.5, Logback 1.6.5, Dropwizard 4.2.40, common-utils 5.1.1 ([#57](https://github.com/pambrose/srcref/pull/57), [#58](https://github.com/pambrose/srcref/pull/58), [#59](https://github.com/pambrose/srcref/pull/59), [#61](https://github.com/pambrose/srcref/pull/61), [#64](https://github.com/pambrose/srcref/pull/64))
- Bump build plugins: buildconfig 6.1.2, detekt 2.0.0-alpha.6, gradle-plugins 1.1.7, Kover 0.9.11, ben-manes versions 0.65.0 ([#57](https://github.com/pambrose/srcref/pull/57), [#58](https://github.com/pambrose/srcref/pull/58), [#59](https://github.com/pambrose/srcref/pull/59), [#63](https://github.com/pambrose/srcref/pull/63), [#64](https://github.com/pambrose/srcref/pull/64))
- Move the ben-manes versions plugin to its new `io.github.ben-manes.versions` plugin id ([#58](https://github.com/pambrose/srcref/pull/58))
- Bump website tooling: zensical 0.0.68, pymdown-extensions 12.1, markdown 3.11, pygments 2.21.0, deepmerge 3.0.1, click 8.5.0, markupsafe 3.0.4, tomli 2.5.0 ([#57](https://github.com/pambrose/srcref/pull/57), [#58](https://github.com/pambrose/srcref/pull/58), [#59](https://github.com/pambrose/srcref/pull/59), [#63](https://github.com/pambrose/srcref/pull/63))
- Add Dependabot version updates for the Gradle version catalog, GitHub Actions, and the website's uv lockfile: weekly, with Gradle minor/patch bumps grouped, a 7-day cooldown, and the Gradle wrapper left to `make upgrade-wrapper` ([#60](https://github.com/pambrose/srcref/pull/60), [#63](https://github.com/pambrose/srcref/pull/63))
- Upgrade GitHub Actions to their latest major versions: checkout v7, setup-java v6, gradle/actions v6, codecov-action v7, setup-python v7, configure-pages v6, upload-pages-artifact v5, deploy-pages v5 ([#62](https://github.com/pambrose/srcref/pull/62))
- Add a zizmor workflow that audits the GitHub Actions workflows and Dependabot config on every push and pull request and uploads findings to code scanning, plus a `make zizmor` target for local audits ([#63](https://github.com/pambrose/srcref/pull/63))
- Harden the GitHub Actions workflows: pin every action to a full commit SHA, set `persist-credentials: false` on checkout, and give the Tests workflow an explicit read-only `permissions` block ([#63](https://github.com/pambrose/srcref/pull/63))
- Add `.gitattributes` to normalize line endings across the repository ([#58](https://github.com/pambrose/srcref/pull/58))
- Add a `workflow_dispatch` trigger to the Tests and Documentation GitHub Actions workflows so both can be started manually ([#58](https://github.com/pambrose/srcref/pull/58))
- Document the GitHub Actions workflows, Dependabot, and zizmor in `CLAUDE.md`, replacing the inaccurate "No CI/CD pipeline" note ([#58](https://github.com/pambrose/srcref/pull/58), [#60](https://github.com/pambrose/srcref/pull/60), [#63](https://github.com/pambrose/srcref/pull/63))
- Fix the README local-run instructions, which pointed at a `build/libs/srcref.jar` the build never produces; use `./gradlew run` or `buildFatJar` + `srcref-all.jar` ([#58](https://github.com/pambrose/srcref/pull/58))
- Correct the `LICENSE.md` reference in `CLAUDE.md` to `LICENSE.txt`, and document `.gitattributes`, `make upgrade-wrapper`, and the two hand-synced copies of `llms.txt` ([#58](https://github.com/pambrose/srcref/pull/58))

There are no public API or behavior changes in this release. The only `src/` changes are the internal simplifications and test cleanup above; the rest is build, dependency, CI, workflow-security, and documentation maintenance.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.2.0...2.3.0

## [v2.2.0](https://github.com/pambrose/srcref/releases/tag/2.2.0) — 2026-07-25

## What's Changed

- Move the experimental `-Xcollection-literals` opt-in from `compileKotlin` to all `KotlinCompile` tasks so test sources can use collection literal syntax; `-Xreturn-value-checker=check` stays scoped to production code ([#53](https://github.com/pambrose/srcref/pull/53))
- Convert `listOf(...)` call sites to `[...]` collection literals in `Main.kt`, `pages/Edit.kt`, and across the test suite ([#53](https://github.com/pambrose/srcref/pull/53))
- Wrap the cache cleanup `thread(...)` call in an explicit discard to satisfy the return-value checker ([#53](https://github.com/pambrose/srcref/pull/53))
- Bump dependencies: Kotlin 2.4.10, Kover 0.9.9, Kotest 6.2.3, Logback 1.6.0, common-utils 3.2.1 ([#53](https://github.com/pambrose/srcref/pull/53))
- Use the spaced `-x test` form of the Gradle exclude flag in the Makefile and docs ([#55](https://github.com/pambrose/srcref/pull/55))

There are no public API changes in this release; the work is internal to the build and source style.

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.1.1...2.2.0

## [v2.1.1](https://github.com/pambrose/srcref/releases/tag/2.1.1) — 2026-07-03

## What's Changed

- Upgrade Gradle wrapper to 9.6.1 ([#51](https://github.com/pambrose/srcref/pull/51))
- Bump dependencies: Kotest 6.2.1, Ktor 3.5.1, Logback 1.5.37, common-utils 2.9.3, and build plugins (buildconfig 6.0.10, detekt 2.0.0-alpha.5, gradle-plugins 1.0.15, maven-publish 0.37.0) ([#51](https://github.com/pambrose/srcref/pull/51))
- Replace the `com.pambrose.stable-versions` plugin with `com.github.ben-manes.versions` 0.54.0 and add a `configureVersions()` block that rejects pre-release dependency updates ([#51](https://github.com/pambrose/srcref/pull/51))
- Reorganize `build.gradle.kts` into `Project.configureX()` extension functions ([#51](https://github.com/pambrose/srcref/pull/51))
- Add `src/test/resources/logback-test.xml` to silence Ktor test-host startup and `CallLogging` request logging during tests ([#51](https://github.com/pambrose/srcref/pull/51))
- Switch the Docker base image to `bellsoft/liberica-openjre-alpine:17`, dropping the separate `apk add openjdk17-jre` step ([#51](https://github.com/pambrose/srcref/pull/51))
- Make the `docker-push` Makefile target depend on `fatjar` so the JAR is built before the multi-arch image ([#51](https://github.com/pambrose/srcref/pull/51))

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.1.0...2.1.1

## [v2.1.0](https://github.com/pambrose/srcref/releases/tag/2.1.0) — 2026-06-03

## What's Changed

- Upgrade Gradle wrapper to 9.5.1 ([#45](https://github.com/pambrose/srcref/pull/45))
- Upgrade dependencies: Kotlin 2.4.0, Ktor 3.5.0, common-utils 2.9.0, kotlin-logging 8.0.4, Dropwizard 4.2.39, Logback 1.5.34, and website tooling (zensical 0.0.43) ([#49](https://github.com/pambrose/srcref/pull/49))
- Enable the Gradle daemon and parallel execution in `gradle.properties`
- Add `check-site` / `upgrade-site` Makefile targets for managing website dependencies
- Abstract website directories to `WEBSITE_DIR` and `SITE_DIR` in the Makefile ([#48](https://github.com/pambrose/srcref/pull/48))
- Run `uv lock` from the website project root in site Makefile targets ([#46](https://github.com/pambrose/srcref/pull/46))
- Add detekt static analysis with baseline and Gradle integration ([#41](https://github.com/pambrose/srcref/pull/41))
- Consolidate build literals and centralize toolchain versions in `gradle/libs.versions.toml` ([#42](https://github.com/pambrose/srcref/pull/42))
- Extract the `coverage-packages` Python report from the Makefile into `scripts/coverage_packages.py` so the recipe is a one-line invocation
- Add `make help` target that auto-discovers `## description` annotations on Makefile targets and prints a colorized listing

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.10...2.1.0

## [v2.0.10](https://github.com/pambrose/srcref/releases/tag/2.0.10) — 2026-05-03

## What's Changed

- Bump Gradle to 9.5, fix `releaseDate` format in Makefile, and update docs edit URI
- Add Kover coverage with Codecov reporting ([#37](https://github.com/pambrose/srcref/pull/37))
- Fix Makefile correctness and parsing issues ([#38](https://github.com/pambrose/srcref/pull/38))
- Tune Codecov config: require CI to pass, disable check annotations, set explicit precision/round, tighten project threshold to 0.5%, mark patch coverage informational, drop empty `flags` from comment layout, and ignore `BuildConfig.kt` ([#39](https://github.com/pambrose/srcref/pull/39))
- Drop `-PuseMavenLocal` flag and `local-build` / `local-tests` Make targets; build now resolves only from `mavenCentral()` ([#39](https://github.com/pambrose/srcref/pull/39))
- Bump dependencies: `common-utils` 2.8.1 → 2.8.2, `kotlin-logging` 8.0.01 → 8.0.02 ([#39](https://github.com/pambrose/srcref/pull/39))

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.9...2.0.10

## [v2.0.9](https://github.com/pambrose/srcref/releases/tag/2.0.9) — 2026-04-25

## What's Changed

- Bump version to 2.0.9
- Bump dependencies: Kotlin 2.3.21, Ktor 3.4.3, common-utils 2.8.1
- Move `repositories {}` to `settings.gradle.kts` via `dependencyResolutionManagement` with `FAIL_ON_PROJECT_REPOS`
- Gate `mavenLocal()` behind `-PuseMavenLocal=true` for opt-in local-artifact resolution
- Add `local-build`, `local-tests`, and `fatjar` Makefile targets
- Replace `.map` with `.forEach` for the Kotlin opt-in language settings loop
- Import `KotlinJvm` instead of using fully-qualified name in `mavenPublishing` configuration
- Make build reproducible via `-PreleaseDate` and `-PbuildTime` Gradle property overrides
- Add explicit `pluginManagement { repositories { ... } }` block to `settings.gradle.kts`
- Enable Gradle build cache (`org.gradle.caching=true`)

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.8...2.0.9

## [v2.0.8](https://github.com/pambrose/srcref/releases/tag/2.0.8) — 2026-04-16

## What's Changed

- Configure Gradle daemon JVM memory to fix metaspace exhaustion ([#32](https://github.com/pambrose/srcref/pull/32))
- Bump to 2.0.8, add license headers, reorganize tests, and enhance docs site ([#33](https://github.com/pambrose/srcref/pull/33))
- Remove navigation tabs from docs site config ([#34](https://github.com/pambrose/srcref/pull/34))
- Bump dependencies, align test packages, and enrich CallLogging ([#35](https://github.com/pambrose/srcref/pull/35))

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.7...2.0.8

## [v2.0.7](https://github.com/pambrose/srcref/releases/tag/2.0.7) — 2026-04-04

## What's Changed

- Fix KDocs 404 caused by path conflict with Zensical output (#23)
- Fix KDocs link to use absolute URL (#24)
- Move non-Kotlin snippets from .kt to .txt files (#25)
- Bump version to 2.0.6, fix Makefile paths and add signing/snapshot targets (#26)
- Add explicit versions to BOM-managed dependencies for Maven publishing (#27)
- Bump to 2.0.7 and support overrideVersion for snapshot publishing (#28)
- Replace deprecated maven-publish API and clean up Urls.kt (#29)
- Extract GPG_ENV variable in Makefile and skip signing without GPG key (#30)
- Migrate common-utils from JitPack to Maven Central and bump dependencies (#31)

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.5...2.0.7

## [v2.0.5](https://github.com/pambrose/srcref/releases/tag/2.0.5) — 2026-04-03

## What's New

### Documentation Website
- Added a full [Zensical](https://zensical.org/)-based documentation site with 7 pages: Getting Started, Query Parameters, Regex Guide, Programmatic API, Advanced Usage, Deployment, and KDocs
- Code examples live in `src/test/kotlin/website/` and are compile-checked by Gradle, imported into docs via pymdownx.snippets
- Added KDocs page linking to Dokka-generated API reference

### CI/CD
- Added GitHub Actions workflow for running tests and linting on pushes and pull requests (`.github/workflows/tests.yml`)
- Added GitHub Actions workflow for building and deploying the documentation site with Dokka KDocs to GitHub Pages (`.github/workflows/docs.yml`)

### Publishing
- Switched from JitPack to Maven Central publishing via vanniktech maven-publish plugin
- Added Dokka javadoc generation and GPG signing
- Added Apache License 2.0

### Build Updates
- Updated Gradle wrapper to 9.4.1
- Updated dependencies: Kotest 6.1.10, Ktor 3.4.2, gradle-plugins 1.0.11, utils 2.6.4
- Added KDoc comments across all source files
- Added Dokka configuration for HTML documentation
- Added documentation link to the srcref edit page header

### Cleanup
- Removed unused `SrcRefDslTag` DSL marker annotation
- Cleaned up jitpack.yml and Makefile targets

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.4...2.0.5

## [v2.0.4](https://github.com/pambrose/srcref/releases/tag/2.0.4) — 2026-03-17

- Update Kotlin to 2.3.20
- Bump dependency versions (gradle-plugins 1.0.10, kotest 6.1.7, utils 2.6.2)

## [v2.0.3](https://github.com/pambrose/srcref/releases/tag/2.0.3) — 2026-03-04

* Update jars

## [v2.0.2](https://github.com/pambrose/srcref/releases/tag/2.0.2) — 2026-03-01

**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.1...2.0.2

## [v2.0.1](https://github.com/pambrose/srcref/releases/tag/2.0.1) — 2026-03-01

## What's Changed
* 2.0.1 by @pambrose in https://github.com/pambrose/srcref/pull/15


**Full Changelog**: https://github.com/pambrose/srcref/compare/2.0.0...2.0.1

## [v2.0.0](https://github.com/pambrose/srcref/releases/tag/2.0.0) — 2026-02-13

* Cleaned up with Claude Code
* Updated jars

## [v1.9.7](https://github.com/pambrose/srcref/releases/tag/1.9.7) — 2025-06-26

* Update jars
* Update to Kotlin 2.2.0

## [v1.9.6](https://github.com/pambrose/srcref/releases/tag/1.9.6) — 2025-03-23

* Update jars

## [v1.9.5](https://github.com/pambrose/srcref/releases/tag/1.9.5) — 2025-03-21

* Update jars

## [v1.9.2](https://github.com/pambrose/srcref/releases/tag/1.9.2) — 2024-12-20

* Update jars

## [v1.9.1](https://github.com/pambrose/srcref/releases/tag/1.9.1) — 2024-12-11

* Update jars

## [v1.8.0](https://github.com/pambrose/srcref/releases/tag/1.8.0) — 2024-10-19

* Update jars

## [v1.7.0](https://github.com/pambrose/srcref/releases/tag/1.7.0) — 2024-10-18

* Update jars

## [v1.6.0](https://github.com/pambrose/srcref/releases/tag/1.6.0) — 2024-06-11

* Update jars

## [v1.4.0](https://github.com/pambrose/srcref/releases/tag/1.4.0) — 2024-01-07

Upgrade to Kotlin 1.9.22

## [v1.3.0](https://github.com/pambrose/srcref/releases/tag/1.3.0) — 2023-12-12

* Add threaddump support
* Upgrade to kotlin 1.9.21
* Upgrade dependencies

## [v1.2.0](https://github.com/pambrose/srcref/releases/tag/1.2.0) — 2023-11-02

* Upgrade to kotlin 1.9.20
* Update jars

## [v1.1.0](https://github.com/pambrose/srcref/releases/tag/1.1.0) — 2023-07-12

* Update to kotlin 1.9.0

## [v1.0.25](https://github.com/pambrose/srcref/releases/tag/1.0.25) — 2023-05-16

Update jars

## [v1.0.24](https://github.com/pambrose/srcref/releases/tag/1.0.24) — 2023-05-07

Update jars

## [v1.0.23](https://github.com/pambrose/srcref/releases/tag/1.0.23) — 2023-04-11

* Adjust for jitpack.io build

## [v1.0.22](https://github.com/pambrose/srcref/releases/tag/1.0.22) — 2023-04-11

* Misc cleanup for jitpack.io jar publiching

## [v1.0.21](https://github.com/pambrose/srcref/releases/tag/1.0.21) — 2023-04-11

* Fix maven publish for jitpack.io jar

## [v1.0.20](https://github.com/pambrose/srcref/releases/tag/1.0.20) — 2023-04-10

* Upgrade logger

## [v1.0.19](https://github.com/pambrose/srcref/releases/tag/1.0.19) — 2023-04-10

* Update to Kotlin 1.8.20

## [v1.0.18](https://github.com/pambrose/srcref/releases/tag/1.0.18) — 2023-01-01

* Update to Kotlin 1.8.0

## [v1.0.17](https://github.com/pambrose/srcref/releases/tag/1.0.17) — 2022-11-20

* Update jars

## [v1.0.15](https://github.com/pambrose/srcref/releases/tag/1.0.15) — 2022-10-19

* Revert back to /error endpoint

## [v1.0.14](https://github.com/pambrose/srcref/releases/tag/1.0.14) — 2022-10-17

* Change /error endpoint to /exception

## [v1.0.13](https://github.com/pambrose/srcref/releases/tag/1.0.13) — 2022-10-12

* Update jars
* Add empty robots.txt endpoint

## [v1.0.12](https://github.com/pambrose/srcref/releases/tag/1.0.12) — 2022-10-03

* Fix reference count on the initial request

## [v1.0.11](https://github.com/pambrose/srcref/releases/tag/1.0.11) — 2022-10-03

* Update jars

## [v1.0.10](https://github.com/pambrose/srcref/releases/tag/1.0.10) — 2022-09-24

* Update jars

## [v1.0.9](https://github.com/pambrose/srcref/releases/tag/1.0.9) — 2022-08-27

* Upgrade jars

## [v1.0.8](https://github.com/pambrose/srcref/releases/tag/1.0.8) — 2022-06-11

* Upgrade to kotlin 1.7.0

## [v1.0.7](https://github.com/pambrose/srcref/releases/tag/1.0.7) — 2022-06-05

* Fix compiler stack overflow issue

## [v1.0.6](https://github.com/pambrose/srcref/releases/tag/1.0.6) — 2022-06-05

* Add banner to server start
* Redirect to www for root tld requests

## [v1.0.5](https://github.com/pambrose/srcref/releases/tag/1.0.5) — 2022-05-30

* Add tooltip support
* Remove ping calls from the log
* Moved Url endpoints into an enum
* Ignore end query params if end regex is missing

## [v1.0.4](https://github.com/pambrose/srcref/releases/tag/1.0.4) — 2022-05-30

* Add support for content caching

## [v1.0.3](https://github.com/pambrose/srcref/releases/tag/1.0.3) — 2022-05-25

* Add support for line ranges
* Improve error handling

## [v1.0.2](https://github.com/pambrose/srcref/releases/tag/1.0.2) — 2022-05-24

* Adjust srcRefUrl() params

## [v1.0.1](https://github.com/pambrose/srcref/releases/tag/1.0.1) — 2022-05-24

* Add encode option to srcrefUrl()

## [v1.0.0](https://github.com/pambrose/srcref/releases/tag/1.0.0) — 2022-05-24

* Initial release

