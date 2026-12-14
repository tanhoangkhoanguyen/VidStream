plugins {
  java
  alias(libs.plugins.spring.boot)
  alias(libs.plugins.spotless)
  jacoco
}

group = "io.github.tanhoangkhoanguyen"

fun git(vararg args: String): Provider<String> =
  providers
    .exec {
      commandLine("git", *args)
      isIgnoreExitValue = true
    }
    .standardOutput
    .asText
    .map { it.trim().ifEmpty { null } }

// Tag v1.2.0 -> 1.2.0; no tag -> 0.0.0-SNAPSHOT+<sha>. "-dirty" marks uncommitted changes.
version =
  git("describe", "--tags", "--dirty", "--match", "v[0-9]*")
    .map { it.removePrefix("v") }
    .orElse(git("describe", "--always", "--dirty").map { "0.0.0-SNAPSHOT+$it" })
    .get()

// No timestamp: the same commit gives the same jar.
springBoot { buildInfo { excludes = setOf("time") } }

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

dependencies {
  // Boot's versions win, as with its dependency-management plugin: fabric8 would lift Jackson
  // past the version Boot is tested with.
  implementation(enforcedPlatform(libs.spring.boot.bom))
  implementation(libs.spring.boot.starter.webmvc)
  implementation(libs.spring.boot.starter.actuator)
  implementation(libs.spring.boot.starter.thymeleaf)
  implementation(libs.spring.boot.starter.security.oauth2.client)
  implementation(libs.spring.boot.starter.restclient)
  implementation(libs.spring.boot.starter.flyway)
  implementation(libs.spring.boot.starter.grpc.server)
  implementation(libs.spring.boot.starter.grpc.client)
  implementation(libs.grpc.protobuf)
  constraints { implementation(libs.guava) }
  implementation(platform(libs.aws.bom))
  // On the JDK's HTTP client: Apache HttpClient on the classpath would become Spring's default
  // for every RestClient (it follows redirects). No async Netty client either.
  implementation(libs.aws.s3) {
    exclude(group = "software.amazon.awssdk", module = "apache5-client")
    exclude(group = "software.amazon.awssdk", module = "apache-client")
    exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
  }
  implementation(libs.aws.url.connection.client)
  // On the JDK's HTTP client, as above: not vert.x.
  implementation(libs.josdk) {
    exclude(group = "io.fabric8", module = "kubernetes-httpclient-vertx-5")
  }
  implementation(libs.fabric8.httpclient.jdk)
  runtimeOnly(libs.micrometer.registry.prometheus)
  runtimeOnly(libs.flyway.database.postgresql)
  // Compile scope: the job listener uses PGConnection.getNotifications.
  implementation(libs.postgresql)

  testImplementation(libs.spring.boot.starter.webmvc.test)
  testImplementation(libs.spring.boot.starter.jdbc.test)
  testImplementation(libs.spring.boot.starter.security.test)
  testImplementation(libs.spring.boot.testcontainers)
  testImplementation(libs.testcontainers.postgresql)
  testImplementation(libs.testcontainers.k3s)
  testImplementation(libs.archunit.junit5)
  testImplementation(libs.wiremock.standalone)
  testImplementation(libs.grpc.inprocess)
  testImplementation(libs.spring.boot.grpc.test)
  testImplementation(libs.awaitility)
  testImplementation(libs.fabric8.crd.generator)
  testRuntimeOnly(libs.junit.platform.launcher)
}

// The worker protocol: Java from src/main/proto. Not the protobuf Gradle plugin: it breaks the
// configuration cache (docs/spikes/grpc.md).
val protocClassifier =
  System.getProperty("os.name").lowercase().let { os ->
    val arch = if (System.getProperty("os.arch") in setOf("aarch64", "arm64")) "aarch_64" else "x86_64"
    when {
      os.startsWith("windows") -> "windows"
      os.startsWith("mac") -> "osx"
      else -> "linux"
    } + "-" + arch
  }

fun tool(lib: Provider<MinimalExternalModuleDependency>): Configuration =
  configurations.detachedConfiguration(
    dependencies.platform(libs.spring.boot.bom.get()),
    dependencies.create(lib.get()).apply {
      (this as ExternalModuleDependency).artifact {
        classifier = protocClassifier
        extension = "exe"
      }
    },
  )

abstract class Protoc : DefaultTask() {
  @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val protoc: ConfigurableFileCollection
  @get:InputFiles @get:PathSensitive(PathSensitivity.NONE) abstract val grpc: ConfigurableFileCollection
  @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val protos: DirectoryProperty
  @get:OutputDirectory abstract val out: DirectoryProperty
  @get:Inject abstract val exec: ExecOperations
  @get:Inject abstract val fs: FileSystemOperations

  @TaskAction
  fun run() {
    // Copies: the executable bit cannot be set on Gradle's cache.
    fun executable(files: ConfigurableFileCollection, name: String): String {
      val copy = temporaryDir.resolve(name)
      files.singleFile.copyTo(copy, overwrite = true).setExecutable(true)
      return copy.path
    }
    val protocExe = executable(protoc, "protoc.exe")
    val grpcExe = executable(grpc, "protoc-gen-grpc-java.exe")
    val dir = out.get().asFile
    fs.delete { delete(dir) }
    dir.mkdirs()
    val sources = protos.get().asFileTree.matching { include("**/*.proto") }.files.map { it.path }
    exec.exec {
      commandLine(
        listOf(
          protocExe,
          "--proto_path=" + protos.get().asFile.path,
          "--plugin=protoc-gen-grpc-java=" + grpcExe,
          "--java_out=" + dir.path,
          "--grpc-java_out=@generated=omit:" + dir.path,
        ) + sources
      )
    }
  }
}

val generateProto =
  tasks.register<Protoc>("generateProto") {
    protoc.from(tool(libs.protobuf.protoc))
    grpc.from(tool(libs.grpc.protoc.plugin))
    protos = layout.projectDirectory.dir("src/main/proto")
    out = layout.buildDirectory.dir("generated/sources/proto")
  }

sourceSets.main { java.srcDir(generateProto.flatMap { it.out }) }

// `check` fails on unformatted code; `spotlessApply` fixes it.
spotless {
  java {
    target("src/**/*.java") // Not the generated sources.
    googleJavaFormat(libs.versions.google.java.format.get())
  }
}

// `*Test`: unit, no I/O. `*IT`: containers, needs Docker.
tasks.test {
  useJUnitPlatform()
  exclude("**/*IT.class")
}

// The patched Label Studio, for the ITs that run it. Built by the Docker CLI: Testcontainers' builder
// has no BuildKit, which the Dockerfile's heredocs need. Docker's cache makes a rerun quick.
val labelStudioImage =
  tasks.register<Exec>("labelStudioImage") {
    val context = rootProject.file("deploy/label-studio")
    inputs.dir(context)
    commandLine("docker", "build", "-q", "-t", "vidstream-label-studio:it", context.path)
  }

val integrationTest =
  tasks.register<Test>("integrationTest") {
    description = "Runs *IT tests against containers."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    include("**/*IT.class")
    shouldRunAfter(tasks.test)
    dependsOn(labelStudioImage)
  }

// Coverage counts unit and integration tests together.
tasks.withType<JacocoReportBase>().configureEach {
  executionData(tasks.test.get(), integrationTest.get())
}

tasks.jacocoTestCoverageVerification {
  finalizedBy(tasks.jacocoTestReport)
  // Left out of the gate. A pattern that matches nothing fails the build.
  val excludes = listOf("**/VidStreamApplication.class", "**/vidstream/proto/**")
  val classes = sourceSets.main.get().output.classesDirs
  classDirectories.setFrom(classes.asFileTree.matching { exclude(excludes) })
  violationRules {
    rule {
      limit {
        counter = "LINE"
        minimum = "0.80".toBigDecimal()
      }
      limit {
        counter = "BRANCH"
        minimum = "0.60".toBigDecimal()
      }
    }
  }
  doFirst {
    val stale = excludes.filter { p -> classes.asFileTree.matching { include(p) }.isEmpty }
    if (stale.isNotEmpty()) throw GradleException("Coverage excludes match nothing: $stale")
  }
}

tasks.check { dependsOn(integrationTest, tasks.jacocoTestCoverageVerification) }

// The whole flow over HTTPS, as a browser: on a cluster from `deploy/overlays/k3d/up.sh smoke`, so
// not in `check`. No main classes: it sees only what a user sees.
val smoke = sourceSets.create("smokeTest")

dependencies {
  "smokeTestImplementation"(enforcedPlatform(libs.spring.boot.bom))
  "smokeTestImplementation"(libs.junit.jupiter)
  "smokeTestImplementation"(libs.assertj.core)
  "smokeTestImplementation"(libs.awaitility)
  "smokeTestImplementation"(libs.jackson.databind)
  "smokeTestRuntimeOnly"(libs.junit.platform.launcher)
}

tasks.register<Test>("smokeTest") {
  description = "Runs the smoke test on the cluster from `deploy/overlays/k3d/up.sh smoke`."
  group = "verification"
  testClassesDirs = smoke.output.classesDirs
  classpath = smoke.runtimeClasspath
  useJUnitPlatform()
  // up.sh's: the JDK's CAs and the cluster's (mkcert).
  val truststore = rootProject.file("deploy/overlays/k3d/truststore.p12")
  systemProperty("javax.net.ssl.trustStore", truststore.path)
  systemProperty("javax.net.ssl.trustStorePassword", "changeit")
  // Each run makes a new dataset: never up to date.
  outputs.upToDateWhen { false }
  doFirst { check(truststore.isFile) { "No $truststore: run deploy/overlays/k3d/up.sh smoke." } }
}

// Only the Boot jar ships, under a fixed name for the Dockerfile; the version is inside.
tasks.jar { enabled = false }

tasks.bootJar { archiveFileName = "vidstream.jar" }
