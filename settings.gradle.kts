pluginManagement {
    val rosettaBuild = providers.gradleProperty("rosetta.gradle.path")
        .getOrElse("../../Rosetta_Library/rosetta-gradle")
    includeBuild(rosettaBuild)
    repositories {
        mavenCentral()
        gradlePluginPortal()
        maven("https://maven.kikugie.dev/releases")
        maven("https://maven.fabricmc.net/")
        maven("https://maven.minecraftforge.net/")
        maven("https://maven.neoforged.net/releases/")
        maven("https://maven.sinytra.org/releases")
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
    id("dev.kikugie.stonecutter") version "0.9.7"
}

rootProject.name = "via-romana"

include(":nexus", ":nexus:core", ":cartography")
project(":nexus").projectDir = file("artifacts/nexus")
project(":nexus:core").projectDir = file("artifacts/nexus/core")
project(":cartography").projectDir = file("artifacts/cartography")

stonecutter {
    for (module in listOf(rootProject, project(":nexus"), project(":cartography"))) {
        create(module.path.removePrefix(":")) {
            val script = if (module == rootProject) "build.mod.gradle.kts" else "../build.library.gradle.kts"
            fun match(version: String, vararg loaders: String) = loaders.forEach { loader ->
                version("$version-$loader", version).buildscript(script)
            }
            match("26.4", "fabric", "neoforge")
            match("26.3", "fabric", "neoforge")
            match("26.2", "fabric", "neoforge")
            match("26.1", "fabric", "neoforge")
            match("1.21.1", "fabric", "neoforge")
            match("1.20.1", "fabric", "forge")
            match("1.18.2", "forge")
            match("1.19.2", "forge")
            vcsVersion = if (module == rootProject) "1.20.1-fabric" else "1.21.1-fabric"
        }
    }
}
