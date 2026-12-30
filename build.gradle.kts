import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask

// The modules are srcref-core, the library, and srcref-server. This build has no code of its own: it sets the plugins'
// versions for both, merges their coverage, and reports dependency updates and security advisories.
plugins {
  base
  alias(libs.plugins.kover)
  alias(libs.plugins.ben.manes.versions)
  alias(libs.plugins.advisories)
  alias(libs.plugins.kotlin) apply false
  alias(libs.plugins.buildconfig) apply false
  alias(libs.plugins.ktor) apply false
  alias(libs.plugins.kotlinter) apply false
  alias(libs.plugins.detekt) apply false
  alias(libs.plugins.dokka) apply false
  alias(libs.plugins.maven.publish) apply false
}

dependencies {
  kover(project(":srcref-core"))
  kover(project(":srcref-server"))
}

// A pre-release qualifier is a `.` or `-` delimiter followed by a known unstable
// keyword. `m\d` matches milestones (`-M1`/`.M2`) without catching stable classifiers
// like `-macos`/`-MR1`, and the `[.-]` delimiter catches both dash-style (`-alpha`)
// and dot-style (Netty's `.Beta1`) qualifiers while leaving `-jre`/`.Final` stable.
val preReleaseQualifier =
  Regex("""[.-](rc|beta|alpha|m\d|cr|snapshot|eap|dev|milestone|pre)""", RegexOption.IGNORE_CASE)

fun isNonStable(version: String): Boolean = preReleaseQualifier.containsMatchIn(version)

tasks.withType<DependencyUpdatesTask>().configureEach {
  notCompatibleWithConfigurationCache("the dependency updates plugin is not compatible with the configuration cache")
  // Reject a pre-release candidate only when the current version is stable. For
  // dependencies we intentionally track on a pre-release line (e.g. a detekt
  // alpha), newer pre-releases are still surfaced as available updates.
  rejectVersionIf {
    isNonStable(candidate.version) && !isNonStable(currentVersion)
  }

  // Prints only what is behind, and what could not be checked. The plugin's own report, which `make versions-all`
  // asks for with --output-formatter=plain, first lists every dependency already up to date.
  outputFormatter {
    val behind = outdated.dependencies.sortedBy { "${it.group}:${it.name}" }
    if (behind.isEmpty()) println("All dependencies are up to date")
    behind.forEach { d ->
      val latest = with(d.available) { release ?: milestone ?: integration }
      println(" - ${d.group}:${d.name} ${d.version} -> $latest")
    }
    unresolved.dependencies.sortedBy { "${it.group}:${it.name}" }.forEach {
      println(" ? ${it.group}:${it.name}:${it.version} could not be checked")
    }
    if (gradle.current.isUpdateAvailable) {
      println(" - Gradle ${gradle.running.version} -> ${gradle.current.version}")
    }
  }
}
