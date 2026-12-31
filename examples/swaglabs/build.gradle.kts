plugins {
    kotlin("jvm") version "2.4.21"
    id("io.github.gradle-nexus.publish-plugin") version "2.0.0" apply false
}

repositories {
    mavenCentral()
}

dependencies {
    // test API (page objects, utility code) is treated as main code here, so this needs to be in `implementation` scope
    implementation("au.concepta:playwright-kotlin:0.15.0")
    testImplementation("org.assertj:assertj-core:3.27.7")
    testImplementation("org.junit.jupiter:junit-jupiter:5.14.4")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:1.14.4")
}

kotlin {
    jvmToolchain(21)
}

tasks.named<Test>("test") {
    useJUnitPlatform { excludeTags("demo") }
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
}

// Records the demo videos, e.g. `./gradlew recordDemos -PdemoVersion=2.1`
tasks.register<Test>("recordDemos") {
    description = "Records the demo videos into the demos directory."
    group = "documentation"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("demo") }
    providers.gradleProperty("demoVersion").orNull?.let { environment("DEMO_VERSION", it) }
    // the application may have changed even if the scripts have not
    outputs.upToDateWhen { false }
}
