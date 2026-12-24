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
        java.include("org/lab/extmem/bench/**")
    }
}

tasks.test {
    useJUnitPlatform()
    maxHeapSize = "2g"
    // Тестовому JVM нужен временный каталог внутри проекта: системный
    // /var/folders в песочнице недоступен.
    val testTmp = layout.buildDirectory.dir("tmp/test")
    doFirst {
        testTmp.get().asFile.mkdirs()
    }
    systemProperty("java.io.tmpdir", testTmp.get().asFile.absolutePath)
}

jmh {
    // Разогрев и число итераций заданы в аннотациях бенчмарка.
    fork.set(1)
    // Необязательные параметры для профилирования:
    //   -PjmhIncludes=SortBenchmark
    //   -PjmhProfiler="async:libPath=/path/libasyncProfiler.dylib;output=collapsed;dir=..."
    providers.gradleProperty("jmhIncludes").orNull?.let {
        includes.set(it.split(","))
    }
    providers.gradleProperty("jmhProfiler").orNull?.let {
        profilers.set(listOf(it))
    }
    resultFormat.set("json")
    resultsFile.set(layout.buildDirectory.file("results/jmh/results.json"))
    humanOutputFile.set(layout.buildDirectory.file("results/jmh/results.txt"))
    // Форк JMH создаёт временный файл, поэтому java.io.tmpdir тоже уводим
    // в каталог сборки: системный /var/folders в песочнице недоступен.
    val jmhTmp = layout.buildDirectory.dir("tmp/jmh").get().asFile
    jmhTmp.mkdirs()
    jvmArgs.set(listOf(
        "-Xms1g",
        "-Xmx1g",
        "-Djava.io.tmpdir=${jmhTmp.absolutePath}",
        "-XX:+UnlockDiagnosticVMOptions",
        "-XX:+DebugNonSafepoints"
    ))
}
