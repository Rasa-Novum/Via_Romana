plugins {
    `java-library`
}

group = "net.rasanovum.nexus"
version = "0.1.0"
base { archivesName = "nexus-core" }

repositories { mavenCentral() }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach { options.release.set(17) }

dependencies {
    // Minecraft supplies fastutil on every supported loader.
    compileOnly("it.unimi.dsi:fastutil:8.5.12")
    testImplementation("it.unimi.dsi:fastutil:8.5.12")
}

val verifyNetwork by tasks.registering(JavaExec::class) {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("net.rasanovum.nexus.NetworkTest")
}
tasks.check { dependsOn(verifyNetwork) }

// NetworkTest is an executable harness, not a JUnit suite.
tasks.test {
    dependsOn(verifyNetwork)
    enabled = false
}
