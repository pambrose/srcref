/*
 *   Copyright © 2026 Paul Ambrose (pambrose@mac.com)
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 */

package com.pambrose.srcref.ci

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainInOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Pull requests go to develop, and master holds the last release, which make release fast-forwards it to (AGENTS.md's
 * Branches). This pins what that rests on: the branches the workflows run on, Dependabot's target, the Base Branch
 * check, the checks a release waits for, the question its review asks, the docs site's deploy, and the release's
 * fast-forward.
 */
class BranchWorkflowTest : StringSpec() {
  init {
    // One that left out develop would never check what is merged, nor the commit release-check reads, and one that left
    // out master would never check a hotfix. A pull_request trigger that names no branches runs for both.
    "every workflow a push or pull request runs should run on develop and master" {
      val triggers =
        workflows().flatMap { file ->
          triggers(file.readLines()).map { (event, on) -> Triple(file.name, event, on) }
        }
      triggers.map { (name, event, _) -> "$name $event" } shouldContainAll
        [
          "base-branch.yml pull_request",
          "docs.yml push",
          "docs.yml pull_request",
          "security.yml push",
          "security.yml pull_request",
          "tests.yml push",
          "tests.yml pull_request",
          "zizmor.yml push",
          "zizmor.yml pull_request",
        ]

      triggers
        .filterNot { (_, event, on) -> on == BOTH || (event == "pull_request" && on.isEmpty()) }
        .shouldBeEmpty()
    }

    // The live site describes the last release, so pull requests and develop build it and only master deploys it.
    "the docs site should deploy from master alone" {
      val docs = WORKFLOWS.resolve("docs.yml").readText()
      val deploy = docs.substringAfter("\n  deploy:\n")
      deploy.lines().first() shouldBe "    if: $ON_MASTER"
      deploy shouldContain "uses: actions/deploy-pages@"
      docs.substringBefore("\n  deploy:\n") shouldContain
        Regex("""- if: ${Regex.escape(ON_MASTER)}\n +uses: actions/upload-pages-artifact@""")
    }

    // Re-running all of a run's jobs uploads the site again, and deploy-pages fails when it finds two artifacts of the
    // name it was given. So each attempt's has its own, which the deploy takes from the build: re-running the deploy
    // alone is another attempt, but the site is still the earlier one's.
    "a re-run of the docs site should deploy the site it built" {
      val (build, deploy) =
        WORKFLOWS.resolve("docs.yml").readText().split("\n  deploy:\n").map { job -> job.lines().map { it.trim() } }
      val name = "github-pages-\${{ github.run_attempt }}"
      build shouldContainInOrder ["outputs:", "artifact: $name"]
      build.dropWhile { "uses: actions/upload-pages-artifact@" !in it } shouldContain "name: $name"
      deploy shouldContain "artifact_name: \${{ needs.build.outputs.artifact }}"
    }

    // A re-run keeps the commit it first ran on, so re-running an older run would put an older site live. A step before
    // the deploy stops it. Its script runs here as the workflow runs it, against a repository made for the test.
    "the docs site should deploy only the commit master is at" {
      val deploy = WORKFLOWS.resolve("docs.yml").readText().substringAfter("\n  deploy:\n")
      val script = script(deploy.substringBefore("uses: actions/deploy-pages@"))

      val server = tempdir()
      val repo = server.resolve("srcref")
      git("init", "--quiet", "--initial-branch=$MASTER", repo.path)
      val (older, latest) =
        List(2) {
          git("-C", repo.path, *COMMITTER, "commit", "--quiet", "--allow-empty", "--message=A release")
          git("-C", repo.path, "rev-parse", "HEAD")
        }

      // Each case is the repository master is read from, the commit the run built, and whether it may deploy.
      [
        Triple("srcref", latest, true),
        Triple("srcref", older, false),
        Triple("unreachable", latest, false),
      ].forEach { (repository, sha, passes) ->
        withClue("a run of ${if (sha == latest) "master's latest" else "an older"} commit, reading $repository") {
          succeeds(
            script,
            mapOf("GITHUB_SERVER_URL" to server.path, "GITHUB_REPOSITORY" to repository, "GITHUB_SHA" to sha),
          ) shouldBe passes
        }
      }
    }

    // setup-gradle saves its cache on the default branch alone unless told otherwise, so pull requests to develop would
    // restore one as old as the last release.
    "every setup-gradle step but the docs build's should save its cache on develop and master" {
      val steps =
        workflows().flatMap { file ->
          file.readText().split("uses: gradle/actions/setup-gradle@").drop(1).map { step ->
            file.name to step.substringBefore("\n      - ").lines().map { it.trim() }
          }
        }
      steps.map { (name, _) -> name }.toSet() shouldBe
        setOf("advisories.yml", "docs.yml", "security.yml", "tests.yml")

      // The docs build is published, so it takes nothing from a cache that the other jobs save to.
      val (docs, others) = steps.partition { (name, _) -> name == "docs.yml" }
      docs.filterNot { (_, lines) -> "cache-disabled: true" in lines }.shouldBeEmpty()
      others.filterNot { (_, lines) -> CACHE_READ_ONLY in lines }.map { (name, _) -> name }.shouldBeEmpty()
    }

    // Dependabot's version updates go where pull requests go. Its security updates ignore target-branch and always open
    // against master, where the Base Branch check fails them until they are retargeted.
    "every Dependabot update should go to develop" {
      val updates = File(".github/dependabot.yml").readText().split("\n  - package-ecosystem: ").drop(1)
      updates.map { it.lines().first() } shouldContainAll ["gradle", "github-actions", "uv", "docker"]
      updates.filterNot { "\n    target-branch: develop\n" in it }.map { it.lines().first() }.shouldBeEmpty()
    }

    // GitHub offers master as a new pull request's base, so the Base Branch check, which master's branch protection
    // requires, fails one into master unless it comes from a hotfix/ branch. Its script runs here as the workflow runs
    // it, with the event's branch names in its environment. It runs for an edit too, so retargeting a pull request to
    // develop replaces its failed run with a passing one.
    "the Base Branch check should let only a hotfix branch's pull request into master" {
      val workflow = WORKFLOWS.resolve("base-branch.yml").readText()
      workflow shouldContain "types: [opened, reopened, synchronize, edited]"
      val script = script(workflow)
      withClue("the branch names are read from the environment, never expanded into the script") {
        script shouldNotContain "\${{"
      }

      // Each case is a pull request's base, its branch, and whether the check passes it.
      [
        Triple(DEVELOP, "add-a-page", true),
        Triple(DEVELOP, "hotfix/cache-crash", true),
        Triple(MASTER, "hotfix/cache-crash", true),
        Triple(MASTER, "add-a-page", false),
        Triple(MASTER, DEVELOP, false),
        Triple(MASTER, "dependabot/gradle/gradle-minor-and-patch", false),
        Triple(MASTER, "hotfix", false),
        Triple(MASTER, "fix/hotfix/cache-crash", false),
      ].forEach { (base, head, passes) ->
        withClue("a pull request from $head into $base") {
          succeeds(script, mapOf("BASE_REF" to base, "HEAD_REF" to head)) shouldBe passes
        }
      }
    }

    // GitHub lists a check only once its job has started, and one push's image scan waits for the last push's, so every
    // check listed can have passed before it starts. The waiting run is listed, so release-check reads the runs too.
    // Its recipe runs here with a gh that lists the checks and runs each case gives it.
    "a release should wait for every workflow run on its commit" {
      val bin = tempdir()
      bin.resolve("gh").apply {
        writeText(
          """
          #!/bin/sh
          case "$2" in */actions/runs*) printenv RUNS ;; *) printenv CHECKS ;; esac
          """.trimIndent(),
        )
        setExecutable(true)
      }
      val path = "$bin${File.pathSeparator}${System.getenv("PATH")}"

      fun passes(
        checks: List<String>,
        runs: List<String>,
      ): Boolean =
        succeeds(
          "make --no-print-directory _check-ci",
          mapOf("PATH" to path, "CHECKS" to checks.joinToString("\n"), "RUNS" to runs.joinToString("\n")),
        )

      val checks = ["completed success test", "completed success image-scan", "completed skipped codeql"]
      val runs = workflows().filter { "push" in triggers(it.readLines()) }.map { "completed success push $it" }
      runs shouldContain "completed success push .github/workflows/security.yml"

      passes(checks, runs) shouldBe true
      passes([], runs) shouldBe false
      runs.forEach { run ->
        withClue("without $run") {
          passes(checks, runs - run) shouldBe false
        }
      }
      // Each case is another check on the commit, and whether the release can go ahead.
      [
        "completed failure published-image-scan" to true,
        "completed failure image-scan-upload" to false,
        "completed cancelled deploy" to false,
        "in_progress null coverage" to false,
      ].forEach { (check, passes) ->
        withClue("with the check $check") {
          passes(checks + check, runs) shouldBe passes
        }
      }
      // Each case is another workflow run on the commit, such as a scan of a develop that hasn't changed for days.
      [
        "completed failure workflow_dispatch .github/workflows/security.yml" to true,
        "pending null workflow_dispatch .github/workflows/security.yml" to false,
        "in_progress null workflow_dispatch .github/workflows/security.yml" to false,
      ].forEach { (run, passes) ->
        withClue("with the run $run") {
          passes(checks, runs + run) shouldBe passes
        }
      }
    }

    // The review lists each commit with the pull request that made it, and marks one that the person releasing didn't
    // merge. It runs here in a repository made for the test, with a curl that names its release, a gh that answers with
    // the commits each case gives it, and a pager that swallows its input, since one would hold the question back.
    "a release's review should list its pull requests, mark what wasn't merged through one, and ask" {
      val bin = tempdir()
      mapOf(
        "curl" to "echo '<release>1.0.0</release>'",
        "gh" to
          """
          while [ $# -gt 1 ]; do [ "$1" = --jq ] && filter=$2; shift; done
          printenv COMMITS | jq -r "${'$'}filter"
          """.trimIndent(),
        "pager" to "cat > /dev/null",
      ).forEach { (name, command) ->
        bin.resolve(name).apply {
          writeText("#!/bin/sh\n$command\n")
          setExecutable(true)
        }
      }
      val repo = tempdir()
      git("init", "--quiet", repo.path)
      git("-C", repo.path, "remote", "add", "origin", repo.path)
      git("-C", repo.path, *COMMITTER, "commit", "--quiet", "--allow-empty", "--message=The last release")
      git("-C", repo.path, "tag", "1.0.0")
      repo.resolve("Makefile").writeText("release:\n")
      git("-C", repo.path, "add", "Makefile")
      git("-C", repo.path, *COMMITTER, "commit", "--quiet", "--message=Add a page (#7)")
      val head = git("-C", repo.path, "rev-parse", "HEAD")

      // What the review prints, or null when the release stops
      fun review(
        commits: List<String>,
        answer: String = "y",
      ): String? {
        val output = repo.resolve("output")
        val passes =
          succeeds(
            """
            echo "${'$'}ANSWER" |
              make --no-print-directory -C "${'$'}REPO" -f "${'$'}PWD/Makefile" _review-release > "${'$'}OUTPUT"
            """.trimIndent(),
            mapOf(
              "PATH" to "$bin${File.pathSeparator}${System.getenv("PATH")}",
              "GIT_PAGER" to "$bin/pager",
              "ANSWER" to answer,
              "REPO" to repo.path,
              "OUTPUT" to output.path,
              "COMMITS" to comparison(commits),
            ),
          )
        return output.readText().takeIf { passes }
      }

      val merged = commit(head, pullRequest(head, mergedBy = "me"))
      val review = review([merged]).shouldNotBeNull().substringBefore("[y/N]")
      review.lines().single { "Add a page" in it }.trim().split(Regex(" {2,}")) shouldBe
        [head.take(7), "#7", "someone", "me", "Add a page"]
      review shouldContain "1 commit, 0 marked !"
      review shouldContain Regex("""Makefile +\| +1 \+""")
      withClue("the changes themselves aren't shown") { review shouldNotContain "+release:" }

      ["N", ""].forEach { answer ->
        withClue("answering '$answer'") { review([merged], answer).shouldBeNull() }
      }
      // Each case is a commit that nobody, or somebody else, merged, or that isn't what its pull request merged.
      [
        commit(head),
        commit(head, pullRequest(head, mergedBy = "someone")),
        commit(head, pullRequest("another", mergedBy = "me")),
      ].forEach { commit ->
        withClue(commit) { review([commit]).shouldNotBeNull() shouldContain Regex("""(?m)^ *! +${head.take(7)} """) }
      }
      withClue("GitHub leaves out a commit that git has") { review([]).shouldBeNull() }
    }

    // make release cuts a release on develop and moves master to it only by a fast-forward: release-check fails a
    // release master couldn't fast-forward to, and release-promote's push is never forced, so it can't drop a hotfix.
    // It runs last, since master's push deploys the docs site, which tells readers to install the version.
    "a release should be cut from develop and fast-forward master to it" {
      File("Makefile").readLines() shouldContainInOrder ["RELEASE_BRANCH ?= develop", "RELEASED_BRANCH := master"]
      recipe("release-check").joinToString("\n") shouldContain
        "git merge-base --is-ancestor origin/$(RELEASED_BRANCH) HEAD"
      recipe("release").filter { it.startsWith("$(MAKE)") }.takeLast(2) shouldBe
        ["$(MAKE) publish-maven-central", "$(MAKE) release-promote"]

      val promote = recipe("release-promote")
      promote shouldContain "@$(MAKE) --no-print-directory docker-verify"
      promote.filter { "git push" in it } shouldBe
        ["""@git push --quiet origin "HEAD:refs/heads/$(RELEASED_BRANCH)" \"""]
    }
  }

  private fun workflows(): List<File> =
    WORKFLOWS.listFiles { file -> file.extension in setOf("yml", "yaml") }.orEmpty().sortedBy { it.name }

  // Each push and pull_request trigger in a workflow's on: block, with the branches it names (empty when none)
  private fun triggers(workflow: List<String>): Map<String, Set<String>> {
    val triggers = mutableMapOf<String, Set<String>>()
    var event = ""
    workflow.dropWhile { it != "on:" }.drop(1).takeWhile { it.startsWith(" ") }.forEach { line ->
      EVENT.matchEntire(line)?.let { match ->
        event = match.groupValues[1]
        if (event in BRANCH_EVENTS) triggers[event] = emptySet()
      }
      BRANCHES.matchEntire(line)?.let { match ->
        if (event in BRANCH_EVENTS) triggers[event] = match.groupValues[1].split(",").map { it.trim() }.toSet()
      }
    }
    return triggers
  }

  // A make target's recipe: its tab-indented lines, without the tabs
  private fun recipe(target: String): List<String> =
    File("Makefile")
      .readLines()
      .dropWhile { !it.startsWith("$target:") }
      .drop(1)
      .takeWhile { it.startsWith("\t") }
      .map { it.trim() }

  // The script of the first step in a workflow's text that has one
  private fun script(steps: String): String {
    steps shouldContain RUN
    return steps.substringAfter(RUN).substringBefore("\n      - ").trimIndent()
  }

  // Whether a script passes, run as a workflow runs it: with bash -e, and its inputs in the environment
  private fun succeeds(
    script: String,
    env: Map<String, String>,
  ): Boolean {
    val process =
      ProcessBuilder("bash", "-e", "-c", script)
        .redirectErrorStream(true)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .apply { environment().putAll(env) }
        .start()
    process.waitFor(SCRIPT_TIMEOUT_SECS, TimeUnit.SECONDS) shouldBe true
    return process.exitValue() == 0
  }

  // GitHub's answer to the review's query, for the commits since the last release
  private fun comparison(commits: List<String>): String =
    """{"data": {"viewer": {"login": "me"}, "repository": {"ref": {"compare": {"commits": {"nodes": $commits}}}}}}"""

  private fun commit(
    oid: String,
    pullRequest: String = "",
  ): String =
    """
    {"oid": "$oid", "message": "Add a page (#7)\n\nMore about it",
     "author": {"name": "someone"}, "associatedPullRequests": {"nodes": [$pullRequest]}}
    """.trimIndent()

  private fun pullRequest(
    mergeCommit: String,
    mergedBy: String,
  ): String =
    """
    {"number": 7, "author": {"login": "someone"}, "mergedBy": {"login": "$mergedBy"},
     "mergeCommit": {"oid": "$mergeCommit"}}
    """.trimIndent()

  private fun git(vararg args: String): String {
    val process = ProcessBuilder("git", *args).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText().trim()
    withClue(output) { process.waitFor() shouldBe 0 }
    return output
  }

  companion object {
    private val WORKFLOWS = File(".github/workflows")
    private const val DEVELOP = "develop"
    private const val MASTER = "master"
    private val BOTH = setOf(DEVELOP, MASTER)
    private const val ON_MASTER = "github.ref == 'refs/heads/master'"
    private const val CACHE_READ_ONLY =
      "cache-read-only: \${{ github.ref != 'refs/heads/develop' && github.ref != 'refs/heads/master' }}"
    private const val RUN = "        run: |\n"
    private const val SCRIPT_TIMEOUT_SECS = 10L

    // So the test's commits need no identity, signature, or hook from the machine's git config
    private val COMMITTER =
      ["user.name=test", "user.email=test@example.com", "commit.gpgsign=false", "core.hooksPath=/dev/null"]
        .flatMap { ["-c", it] }
        .toTypedArray()

    private val BRANCH_EVENTS = setOf("push", "pull_request", "pull_request_target")
    private val EVENT = Regex("""^ {2}([a-z_]+):.*""")
    private val BRANCHES = Regex("""^ {4}branches: \[(.*)]\s*""")
  }
}
