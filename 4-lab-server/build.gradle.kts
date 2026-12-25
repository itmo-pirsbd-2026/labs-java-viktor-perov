import com.google.protobuf.gradle.id

plugins {
    java
    application
    id("com.google.protobuf") version "0.10.1"
}

group = "org.lab"
version = "1.0.0"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform("io.grpc:grpc-bom:1.86.0"))
    implementation("io.grpc:grpc-netty-shaded")
    implementation("io.grpc:grpc-protobuf")
    implementation("io.grpc:grpc-stub")
    implementation("io.grpc:grpc-services")
    // Generated gRPC stubs ссылаются на javax.annotation.Generated.
    compileOnly("javax.annotation:javax.annotation-api:1.3.2")

    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    // TestLauncher компилируется в src/test и использует JUnit Platform.
    testImplementation("org.junit.platform:junit-platform-launcher")
    testImplementation("org.junit.platform:junit-platform-engine")
    testImplementation("io.grpc:grpc-stub")
}

protobuf {
    protoc {
        artifact = "com.google.protobuf:protoc:3.25.9"
    }
    plugins {
        id("grpc") {
            artifact = "io.grpc:protoc-gen-grpc-java:1.86.0"
        }
    }
    generateProtoTasks {
        all().configureEach {
            plugins {
                id("grpc")
            }
        }
    }
}

application {
    mainClass.set("org.lab.capacity.Main")
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}

val osName = System.getProperty("os.name").lowercase()
val nativeLibName = if (osName.contains("mac")) "libcapacity.dylib" else "libcapacity.so"
val nativeLib = layout.buildDirectory.file("native/$nativeLibName")
// В CI native-библиотека приходит артефактом из отдельной Go-джобы.
val skipNative = providers.gradleProperty("skipNative").isPresent

val buildNative = tasks.register<Exec>("buildNative") {
    group = "build"
    description = "Builds the Go c-shared engine library"
    workingDir = file("native")
    environment("CGO_ENABLED", "1")
    commandLine(
        "go", "build", "-buildmode=c-shared", "-trimpath",
        "-o", nativeLib.get().asFile.absolutePath, "."
    )
    doFirst {
        nativeLib.get().asFile.parentFile.mkdirs()
    }
    inputs.files(fileTree("native") { include("**/*.go", "**/go.mod", "**/go.sum") })
    outputs.file(nativeLib)
}

tasks.test {
    useJUnitPlatform()
    if (!skipNative) {
        dependsOn(buildNative)
    }
    val testTmp = layout.buildDirectory.dir("tmp/test").get().asFile
    doFirst {
        testTmp.mkdirs()
    }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    systemProperty("java.io.tmpdir", testTmp.absolutePath)
    systemProperty("capacity.library.path", nativeLib.get().asFile.absolutePath)
    systemProperty(
        "capacity.example.spec",
        file("examples/capacity-spec.yaml").absolutePath
    )
}

tasks.named<JavaExec>("run") {
    if (!skipNative) {
        dependsOn(buildNative)
    }
    val runTmp = layout.buildDirectory.dir("tmp/run").get().asFile
    doFirst {
        runTmp.mkdirs()
    }
    jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=${runTmp.absolutePath}")
    environment("CAPACITY_ENGINE_LIB", nativeLib.get().asFile.absolutePath)
}

val smokeSpec = providers.gradleProperty("spec").orElse("examples/capacity-spec.yaml")
val smokeMode = providers.gradleProperty("mode").orElse("analytic")

tasks.register<JavaExec>("smoke") {
    group = "verification"
    description = "Runs an in-process gRPC analytic/full smoke"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("org.lab.capacity.tools.SmokeClient")
    if (!skipNative) {
        dependsOn(buildNative)
    }
    doFirst {
        val tmp = layout.buildDirectory.dir("tmp/smoke").get().asFile
        tmp.mkdirs()
        jvmArgs("--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=${tmp.absolutePath}")
        systemProperty("capacity.library.path", nativeLib.get().asFile.absolutePath)
        args(smokeSpec.get(), smokeMode.get())
    }
}

val loadTarget = providers.gradleProperty("target").orElse("127.0.0.1:18080")
val loadSpec = providers.gradleProperty("spec").orElse("examples/capacity-spec.yaml")
val loadRequests = providers.gradleProperty("requests").orElse("1000")
val loadConcurrency = providers.gradleProperty("concurrency").orElse("32")

tasks.register<JavaExec>("loadClient") {
    group = "verification"
    description = "Runs the gRPC load client against a running server"
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("org.lab.capacity.tools.LoadClient")
    doFirst {
        args(loadTarget.get(), loadSpec.get(), loadRequests.get(), loadConcurrency.get())
    }
}

tasks.jar {
    manifest {
        attributes("Main-Class" to "org.lab.capacity.Main")
    }
}
