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
import io.kotest.core.test.TestScope
import io.kotest.engine.spec.tempdir
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldContainInOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Pull requests go to develop, and master holds the last release, which make release fast-forwards it to (AGENTS.md's
 * Branches). This pins what that rests on: the branches the workflows run on, Dependabot's target, the Base Branch
 * check, the checks a release waits for, the docs site's deploy, and the release's fast-forward.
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

    // The live site describes the last release, so a push to develop builds it and only master deploys it.
    "the docs site should deploy from master alone" {
      val docs = WORKFLOWS.resolve("docs.yml").readText()
      val deploy = docs.substringAfter("\n  deploy:\n")
      deploy.lines().first() shouldBe "    if: $ON_MASTER"
      deploy shouldContain "uses: actions/deploy-pages@"
      docs.substringBefore("\n  deploy:\n") shouldContain
        Regex("""- if: ${Regex.escape(ON_MASTER)}\n +uses: actions/upload-pages-artifact@""")
    }

    // A re-run keeps the commit it first ran on, so re-running an older run would put an older site live. A step before
    // the deploy stops it. Its script runs here as the workflow runs it, against a repository made for the test.
    "the docs site should deploy only the commit master is at" {
      val deploy = WORKFLOWS.resolve("docs.yml").readText().substringAfter("\n  deploy:\n")
      val beforeDeploy = deploy.substringBefore("uses: actions/deploy-pages@")
      beforeDeploy shouldContain "        run: |\n"
      val script = beforeDeploy.substringAfter("        run: |\n").substringBefore("\n      - ").trimIndent()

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
    "every setup-gradle step should save its cache on develop and master, but for the published docs build" {
      val steps =
        workflows().flatMap { file ->
          file.readText().split("uses: gradle/actions/setup-gradle@").drop(1).map { step ->
            file.name to step.substringBefore("\n      - ").lines().map { it.trim() }
          }
        }
      steps.map { (name, _) -> name }.toSet() shouldBe setOf("docs.yml", "security.yml", "tests.yml")
      steps.filterNot { (_, lines) -> CACHE_READ_ONLY in lines }.map { (name, _) -> name }.shouldBeEmpty()

      // The docs build on master is the one that's published, so it takes nothing from a cache other jobs save to.
      steps.filter { (_, lines) -> CACHE_DISABLED_ON_MASTER in lines }.map { (name, _) -> name } shouldBe ["docs.yml"]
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
      val script = workflow.substringAfter("        run: |\n").trimIndent()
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
          passesBaseBranch(script, base, head) shouldBe passes
        }
      }
    }

    // GitHub lists a check only once its job has started, so release-check has to name the ones it waits for: the image
    // scan of one push waits for the last push's, and until it starts, everything listed can have passed. A job counts
    // here if every push runs it, so a new or renamed one that release-check doesn't name fails this.
    "a release should wait for every check a push runs" {
      val checks =
        workflows().map { it.readLines() }.filter { "push" in triggers(it) }.flatMap { unconditionalJobs(it) }
      checks shouldContainAll ["build", "image-scan", "test", "zizmor"]
      val passed = checks.map { "completed success $it" }

      passesReleaseCheck(passed) shouldBe true
      checks.forEach { check ->
        withClue("without $check") {
          passesReleaseCheck(passed - "completed success $check") shouldBe false
        }
      }
      // Each case is another check run on the commit, and whether the release can go ahead.
      [
        "completed skipped codeql" to true,
        "completed failure published-image-scan" to true,
        "in_progress null published-image-scan" to true,
        "completed failure image-scan-upload" to false,
        "completed cancelled deploy" to false,
        "in_progress null image-scan" to false,
        "queued null coverage" to false,
      ].forEach { (run, passes) ->
        withClue("with $run") {
          passesReleaseCheck(passed + run) shouldBe passes
        }
      }
      withClue("a skipped image scan scanned nothing") {
        passesReleaseCheck(passed - "completed success image-scan" + "completed skipped image-scan") shouldBe false
      }
      withClue("no checks at all") {
        passesReleaseCheck([]) shouldBe false
      }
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

  // The jobs in a workflow that run whenever it does: those with no if: and no needs:
  private fun unconditionalJobs(workflow: List<String>): List<String> {
    val conditional = mutableMapOf<String, Boolean>()
    var job = ""
    workflow.dropWhile { it != "jobs:" }.drop(1).forEach { line ->
      JOB.matchEntire(line)?.let { match ->
        job = match.groupValues[1]
        conditional[job] = false
      }
      if (line.startsWith("    if:") || line.startsWith("    needs:")) conditional[job] = true
    }
    return conditional.filterValues { !it }.keys.toList()
  }

  // Runs release-check's look at HEAD's checks, with a gh that lists these: each a status, a conclusion, and a name
  private fun TestScope.passesReleaseCheck(runs: List<String>): Boolean {
    val bin = tempdir()
    bin.resolve("runs").writeText(runs.joinToString("") { "$it\n" })
    bin.resolve("gh").apply {
      writeText("#!/bin/sh\ncat '$bin/runs'\n")
      setExecutable(true)
    }
    val path = "$bin${File.pathSeparator}${System.getenv("PATH")}"
    return succeeds("make --no-print-directory _check-ci", mapOf("PATH" to path))
  }

  // A make target's recipe: its tab-indented lines, without the tabs
  private fun recipe(target: String): List<String> =
    File("Makefile")
      .readLines()
      .dropWhile { !it.startsWith("$target:") }
      .drop(1)
      .takeWhile { it.startsWith("\t") }
      .map { it.trim() }

  private fun passesBaseBranch(
    script: String,
    base: String,
    head: String,
  ): Boolean = succeeds(script, mapOf("BASE_REF" to base, "HEAD_REF" to head))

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
    private const val CACHE_DISABLED_ON_MASTER = "cache-disabled: \${{ $ON_MASTER }}"
    private const val SCRIPT_TIMEOUT_SECS = 10L

    // So the test's commits need no identity, signature, or hook from the machine's git config
    private val COMMITTER =
      ["user.name=test", "user.email=test@example.com", "commit.gpgsign=false", "core.hooksPath=/dev/null"]
        .flatMap { ["-c", it] }
        .toTypedArray()

    private val BRANCH_EVENTS = setOf("push", "pull_request", "pull_request_target")
    private val EVENT = Regex("""^ {2}([a-z_]+):.*""")
    private val JOB = Regex("""^ {2}([a-z-]+):$""")
    private val BRANCHES = Regex("""^ {4}branches: \[(.*)]\s*""")
  }
}
