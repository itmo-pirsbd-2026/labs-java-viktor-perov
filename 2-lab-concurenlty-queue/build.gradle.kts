plugins {
    java
    id("me.champeau.jmh") version "0.7.2"
}

group = "com.lab"
version = "1.0-SNAPSHOT"

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.openjdk.jmh:jmh-core:1.37")
    annotationProcessor("org.openjdk.jmh:jmh-generator-annprocess:1.37")

    testImplementation(platform("org.junit:junit-bom:5.10.2"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

sourceSets {
    named("jmh") {
        java.srcDir("src/main/java")
        java.include("org/lab/queue/bench/**")
    }
}

tasks.test {
    useJUnitPlatform()
}

jmh {
    warmupIterations.set(3)
    iterations.set(5)
    fork.set(1)
    // Режим и единицы времени заданы в аннотациях бенчмарков.
    // gc — аллокации и сборки, stack — верхние стеки без внешнего профайлера.
    profilers.set(listOf("gc", "stack"))
    resultFormat.set("json")
    resultsFile.set(layout.buildDirectory.file("results/jmh/results.json"))
    humanOutputFile.set(layout.buildDirectory.file("results/jmh/results.txt"))
    jvmArgs.set(listOf(
        "-Xms2g",
        "-Xmx2g",
        "-XX:+UnlockDiagnosticVMOptions",
        "-XX:+DebugNonSafepoints"
    ))
}
