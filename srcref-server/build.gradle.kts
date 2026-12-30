import dev.detekt.gradle.Detekt
import dev.detekt.gradle.DetektCreateBaselineTask
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.gradle.api.tasks.testing.logging.TestLogEvent
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// The server, which ships as the Docker image and the fat JAR. It isn't published to Maven Central; the library it uses,
// srcref-core, is.
plugins {
  alias(libs.plugins.kotlin)
  alias(libs.plugins.buildconfig)
  alias(libs.plugins.ktor)
  alias(libs.plugins.kotlinter)
  alias(libs.plugins.kover)
  alias(libs.plugins.detekt)
}

// Version and group are defined in gradle.properties; also update version refs in README.md and website/srcref/docs/{api,getting-started}.md
providers.gradleProperty("overrideVersion").orNull?.let { version = it }

val detektConfigDir = "$rootDir/config/detekt"
val jvmTargetVersion = libs.versions.jvm.get()
val jreVersion = libs.versions.jre.get()

val formatter = DateTimeFormatter.ofPattern("MM/dd/yyyy")!!
val releaseDate = providers.gradleProperty("releaseDate").orNull ?: LocalDate.now().format(formatter)!!
val buildTime = providers.gradleProperty("buildTime").orNull?.toLong() ?: System.currentTimeMillis()

buildConfig {
  // Both would otherwise follow this project's name, srcref-server
  packageName("com.pambrose.srcref")
  buildConfigField("String", "NAME", "\"${rootProject.name}\"")
  buildConfigField("String", "VERSION", "\"${project.version}\"")
  buildConfigField("String", "RELEASE_DATE", "\"$releaseDate\"")
  buildConfigField("long", "BUILD_TIME", "${buildTime}L")
}

application {
  mainClass = "com.pambrose.srcref.Main"
  applicationName = rootProject.name
}

dependencies {
  implementation(project(":srcref-core"))
  implementation(libs.kotlin.coroutines)
  implementation(libs.bundles.ktor)
  implementation(libs.bundles.common.utils)
  implementation(libs.bundles.dropwizard)
  implementation(libs.micrometer.prometheus)
  implementation(libs.prometheus.proxy.ktor)
  // Prometheus Proxy brings in Jackson, at a version with known vulnerabilities; the BOM raises all of its modules
  implementation(platform(libs.jackson.bom))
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

fun Project.configureKotlin() {
  kotlin {
    jvmToolchain(jvmTargetVersion.toInt())

    sourceSets.all {
      listOf(
        "kotlin.time.ExperimentalTime",
        "kotlinx.coroutines.DelicateCoroutinesApi",
        "kotlin.concurrent.atomics.ExperimentalAtomicApi",
        "com.pambrose.srcref.InternalSrcrefApi",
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
  // The code is compiled for jvmTargetVersion, as the library is, but the Docker image runs it on jreVersion. Run the
  // tests there, so they cover the Java that production uses. Gradle downloads that JDK through the foojay resolver in
  // settings.gradle.kts if it isn't installed.
  tasks.withType<Test>().configureEach {
    // Kotest runs on the JUnit Platform.
    useJUnitPlatform()
    // A --tests filter applies to srcref-core's tests too, so one that names only its specs mustn't fail here.
    filter.isFailOnNoMatchingTests = false

    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(jreVersion)) })
    // Jansi loads a native library; without --enable-native-access, Java 22+ warns that a future release will block
    // the call. Netty (brought by prometheus-proxy's gRPC transport) uses sun.misc.Unsafe for direct buffers on
    // Java 24+. The Dockerfile's ENTRYPOINT passes the same flags.
    jvmArgs("--enable-native-access=ALL-UNNAMED", "--sun-misc-unsafe-memory-access=allow")
    // module() reads the PROMETHEUS_* variables through configureMetrics(), and PROMETHEUS_PROXY or the agent's own
    // PROXY_HOSTNAME starts the embedded agent. Drop them, so a developer's shell can't start an agent in every
    // testApplication { module() } or change the settings the tests expect.
    environment.keys.removeIf { it.startsWith("PROMETHEUS_") || it == "PROXY_HOSTNAME" }

    // BranchWorkflowTest reads the workflows, dependabot.yml, and the Makefile's release targets, by their paths in the
    // repository.
    workingDir = rootDir
    inputs.dir(rootProject.file(".github")).withPropertyName("githubConfig")
      .withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.file(rootProject.file("Makefile")).withPropertyName("makefile").withPathSensitivity(PathSensitivity.NONE)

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
      archiveFileName.set("${rootProject.name}-all.jar")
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
