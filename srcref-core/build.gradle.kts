import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinJvm
import com.vanniktech.maven.publish.SourcesJar

// The library: Api.srcrefUrl(), published to Maven Central as com.pambrose:srcref. The server, srcref-server, uses it but
// isn't published, so what the server depends on never reaches the library's users.
plugins {
  alias(libs.plugins.kotlin)
  alias(libs.plugins.maven.publish)
  alias(libs.plugins.dokka)
  alias(libs.plugins.kover)
  alias(libs.plugins.detekt)
  alias(libs.plugins.kotlinter)
}

// Set by the snapshot targets in the Makefile
providers.gradleProperty("overrideVersion").orNull?.let { version = it }

val libraryArtifactId = "srcref"
val projectUrl = "https://github.com/pambrose/srcref"

base.archivesName = libraryArtifactId

// No dependencies but the Kotlin standard library: anything added here reaches everyone who uses the library.
dependencies {
  testImplementation(libs.kotest)
  // The escaping SrcrefUrls replaced, which its tests compare against
  testImplementation(libs.commons.text)
}

kotlin {
  // Also the Java the tests run on, since it's the oldest the library supports
  jvmToolchain(libs.versions.jvm.get().toInt())
  sourceSets.all { languageSettings.optIn("com.pambrose.srcref.InternalSrcrefApi") }
}

tasks.compileKotlin {
  compilerOptions.freeCompilerArgs.add("-Xreturn-value-checker=check")
}

tasks.test {
  useJUnitPlatform()
  // `./gradlew test --tests "FileTests"` filters this task too; a filter that names none of its specs runs none, rather
  // than failing the build
  filter.isFailOnNoMatchingTests = false
}

kotlinter {
  reporters = arrayOf("checkstyle", "plain")
}

detekt {
  toolVersion = libs.versions.detekt.get()
  config.setFrom(rootProject.file("config/detekt/detekt.yml"))
  buildUponDefaultConfig = true
}

dokka {
  moduleName.set(libraryArtifactId)
  pluginsConfiguration.html {
    homepageLink.set(projectUrl)
    footerMessage.set(libraryArtifactId)
  }
}

mavenPublishing {
  configure(
    KotlinJvm(
      javadocJar = JavadocJar.Dokka("dokkaGeneratePublicationHtml"),
      sourcesJar = SourcesJar.Sources(),
    ),
  )
  coordinates(artifactId = libraryArtifactId)

  pom {
    name.set(libraryArtifactId)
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
