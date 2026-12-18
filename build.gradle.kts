import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar
import dev.detekt.gradle.Detekt
import dev.detekt.gradle.DetektCreateBaselineTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.time.LocalDate
import java.time.format.DateTimeFormatter

plugins {
  alias(libs.plugins.kotlin)
  alias(libs.plugins.buildconfig)
  alias(libs.plugins.ktor)
  alias(libs.plugins.kotlinter)
  alias(libs.plugins.dokka)
  alias(libs.plugins.kover)
  alias(libs.plugins.maven.publish)
  alias(libs.plugins.detekt)
  alias(libs.plugins.ben.manes.versions)
}

// Version and group are defined in gradle.properties; also update version refs in README.md and website/srcref/docs/{api,getting-started}.md
providers.gradleProperty("overrideVersion").orNull?.let { version = it }

val projectUrl = "https://github.com/pambrose/srcref"
val detektConfigDir = "$rootDir/config/detekt"
val jvmTargetVersion = libs.versions.jvm.get()
val jreVersion = libs.versions.jre.get()

val formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")!!
val releaseDate = providers.gradleProperty("releaseDate").orNull ?: LocalDate.now().format(formatter)!!
val buildTime = providers.gradleProperty("buildTime").orNull?.toLong() ?: System.currentTimeMillis()

buildConfig {
  buildConfigField("String", "NAME", "\"${project.name}\"")
  buildConfigField("String", "VERSION", "\"${project.version}\"")
  buildConfigField("String", "RELEASE_DATE", "\"$releaseDate\"")
  buildConfigField("long", "BUILD_TIME", "${buildTime}L")
}

application {
  mainClass = "com.pambrose.srcref.Main"
}

dependencies {
  implementation(libs.kotlin.coroutines)
  implementation(libs.bundles.ktor)
  implementation(libs.bundles.common.utils)
  implementation(libs.bundles.dropwizard)
  implementation(libs.micrometer.prometheus)
  implementation(libs.prometheus.proxy.ktor)
  implementation(libs.commons.text)
  implementation(libs.logback)
  implementation(libs.kotlin.logging)

  testImplementation(libs.kotest)
  testImplementation(libs.ktor.server.test.host)
}

configureKotlin()
configureTesting()
configureKotlinter()
configureKtor()
configureDetekt()
configureDokka()
configurePublishing()
configureVersions()

fun Project.configureKotlin() {
  kotlin {
    jvmToolchain(jvmTargetVersion.toInt())

    sourceSets.all {
      listOf(
        "kotlin.time.ExperimentalTime",
        "kotlinx.coroutines.DelicateCoroutinesApi",
        "kotlin.concurrent.atomics.ExperimentalAtomicApi",
      ).forEach { languageSettings.optIn(it) }
    }
  }

  // Collection literals are experimental, so they need the opt-in flag on every
  // compilation that uses them — production and test alike.
  tasks.withType<KotlinCompile>().configureEach {
    compilerOptions {
      freeCompilerArgs.add("-Xcollection-literals")
    }
  }

  // Run the unused-return-value checker over production code only. Kotest's
  // assertion DSL (e.g. shouldBe) returns its receiver, and tests intentionally
  // discard that result, so applying the checker to the test source set would
  // emit only false-positive warnings.
  tasks.named<KotlinCompile>("compileKotlin") {
    compilerOptions {
      freeCompilerArgs.add("-Xreturn-value-checker=check")
    }
  }
}

fun Project.configureTesting() {
  // The code is compiled for jvmTargetVersion, so library users can stay on it, but the Docker image runs it on
  // jreVersion. Run the tests there, so they cover the Java that production uses. Gradle downloads that JDK
  // through the foojay resolver in settings.gradle.kts if it isn't installed.
  tasks.withType<Test>().configureEach {
    // Kotest runs on the JUnit Platform.
    useJUnitPlatform()

    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(jreVersion)) })
    // Jansi loads a native library; without --enable-native-access, Java 22+ warns that a future release will block
    // the call. Netty (brought by prometheus-proxy's gRPC transport) uses sun.misc.Unsafe for direct buffers on
    // Java 24+. The Dockerfile's ENTRYPOINT passes the same flags.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
    // module() reads the PROMETHEUS_* variables through configureMetrics(), and PROMETHEUS_PROXY or the agent's own
    // PROXY_HOSTNAME starts the embedded agent. Drop them, so a developer's shell can't start an agent in every
    // testApplication { module() } or change the settings the tests expect.
    environment.keys.removeIf { it.startsWith("PROMETHEUS_") || it == "PROXY_HOSTNAME" }

    // BranchWorkflowTest reads the workflows, dependabot.yml, and the Makefile's release targets.
    inputs.dir(".github").withPropertyName("githubConfig").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file("Makefile").withPropertyName("makefile").withPathSensitivity(PathSensitivity.NONE)

    testLogging {
      events = setOf(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED)
      exceptionFormat = TestExceptionFormat.FULL
      showStandardStreams = false
    }
  }
}

fun Project.configureKotlinter() {
  kotlinter {
    reporters = arrayOf("checkstyle", "plain")
  }
}

fun Project.configureKtor() {
  ktor {
    fatJar {
      archiveFileName.set("${project.name}-all.jar")
    }
  }
}

fun Project.configureDetekt() {
  detekt {
    toolVersion = libs.versions.detekt.get()
    config.setFrom(files("$detektConfigDir/detekt.yml"))
    baseline = file("$detektConfigDir/detekt-baseline.xml")
    buildUponDefaultConfig = true
  }

  tasks.withType<Detekt>().configureEach {
    jvmTarget.set(jvmTargetVersion)
    reports {
      html.required.set(false)
      checkstyle.required.set(false)
    }
  }

  tasks.withType<DetektCreateBaselineTask>().configureEach {
    jvmTarget.set(jvmTargetVersion)
  }
}

fun Project.configureDokka() {
  dokka {
    moduleName.set(project.name)
    pluginsConfiguration.html {
      homepageLink.set(projectUrl)
      footerMessage.set(project.name)
    }
  }
}

fun Project.configurePublishing() {
  mavenPublishing {
    configure(
      KotlinJvm(
        javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
        sourcesJar = SourcesJar.Sources(),
      ),
    )

    pom {
      name.set(project.name)
      description.set("Dynamic Line-Specific GitHub Permalinks")
      url.set(projectUrl)
      licenses {
        license {
          name.set("Apache License 2.0")
          url.set("https://www.apache.org/licenses/LICENSE-2.0")
        }
      }
      developers {
        developer {
          id.set("pambrose")
          name.set("Paul Ambrose")
          email.set("pambrose@srcref.com")
        }
      }
      scm {
        connection.set("scm:git:git://github.com/pambrose/srcref.git")
        developerConnection.set("scm:git:ssh://github.com/pambrose/srcref.git")
        url.set(projectUrl)
      }
    }

    publishToMavenCentral(automaticRelease = true)
    // Skip signing when no GPG key is provided (e.g., local publishing)
    if (project.findProperty("signingInMemoryKey") != null) {
      signAllPublications()
    }
  }
}

fun Project.configureVersions() {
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
}

