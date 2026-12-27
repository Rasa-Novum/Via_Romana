import java.util.Properties

plugins {
    id("dev.kikugie.stonecutter")
    id("net.rasanovum.rosetta.stonecutter")
    id("net.rasanovum.rosetta.shaders") apply false
    id("net.rasanovum.rosetta.data") apply false
    id("com.diffplug.spotless") version "8.10.2"
    id("co.uzzu.dotenv.gradle") version "4.0.0"
    id("fabric-loom") version "1.17.20" apply false
    id("net.neoforged.moddev") version "2.0.147" apply false
    id("net.neoforged.moddev.legacyforge") version "2.0.147" apply false
    id ("dev.kikugie.postprocess.jsonlang") version "2.1-beta.4" apply false
    id("me.modmuss50.mod-publish-plugin") version "0.8.+" apply false
}

stonecutter.active("1.21.1-fabric")
rosettaStonecutter { profiles.set(setOf("common", "legacy1192Registries", "widgets", "rendering", "vanillaPackages", "guiMethods")) }

stonecutter {
    parameters {
        val targetProperties = Properties().apply {
            rootProject.file("versions/${node.metadata.project}/gradle.properties").inputStream().use(::load)
        }
        constants.put("has_xaero", targetProperties.getProperty("deps.xaeroworldmap")?.let { it != "[VERSIONED]" } == true)



        replacements.string {
            direction = eval(node.metadata.version, ">=26.2")
            replace("journeymap.api.v2.client.display.Context", "journeymap.api.v2.common.Context")
        }

    }

    tasks {
        order("publishModrinth")
        order("publishCurseforge")
    }
}

for (version in stonecutter.versions.map { it.version }.distinct()) {
    tasks.register("publish$version") {
        group = "publishing"
        dependsOn(stonecutter.tasks.named("publishMods") { metadata.version == version }.map { it.values })
    }
}

for (project in stonecutter.versions) {
    val loader = project.project.substringAfterLast('-').replaceFirstChar { it.titlecase() }
    val version = project.version
    val taskName = "publish$version$loader"
    
    tasks.register(taskName) {
        group = "publishing"
        dependsOn(stonecutter.tasks.named("publishMods") { 
            metadata.project == project.project
        }.map { it.values })
    }
}

val mavenTargets = stonecutter.versions.map { it.project }

tasks.register("publishCartographyMavenArtifacts") {
    group = "publishing"
    description = "Publishes the supported Cartography jars into build/maven-repository."
    dependsOn(mavenTargets.map { ":cartography:$it:publishLibraryPublicationToLocalRepository" })
}

tasks.register("publishNexusMavenArtifacts") {
    group = "publishing"
    description = "Publishes the supported Nexus jars into build/maven-repository."
    dependsOn(mavenTargets.map { ":nexus:$it:publishLibraryPublicationToLocalRepository" })
}

tasks.register("publishMavenArtifacts") {
    group = "publishing"
    description = "Publishes the supported Cartography and Nexus jars into build/maven-repository."
    dependsOn("publishCartographyMavenArtifacts", "publishNexusMavenArtifacts")
}

repositories { mavenCentral() }

val checkstyleClasspath = configurations.create("checkstyleClasspath") {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(org.gradle.api.attributes.Usage.USAGE_ATTRIBUTE, objects.named(org.gradle.api.attributes.Usage.JAVA_RUNTIME))
        attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE, objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment.STANDARD_JVM))
    }
}
dependencies {
    checkstyleClasspath("com.puppycrawl.tools:checkstyle:10.21.4")
}

tasks.register<JavaExec>("checkstyleMaps") {
    group = "verification"
    description = "Run Checkstyle on cartography and via-romapa production Java sources."
    classpath = checkstyleClasspath
    mainClass.set("com.puppycrawl.tools.checkstyle.Main")
    args(
        "-c", rootProject.file("config/checkstyle/checkstyle.xml").absolutePath,
        rootProject.file("artifacts/cartography/src/main/java").absolutePath,
        rootProject.file("artifacts/via-romapa/src/main/java").absolutePath
    )
}

spotless {
    setEnforceCheck(false)
    java {
        target(fileTree(rootDir) {
            include("src/*/java/**/*.java", "artifacts/nexus/src/*/java/**/*.java",
                "artifacts/nexus/core/src/*/java/**/*.java", "artifacts/cartography/src/*/java/**/*.java", "artifacts/via-romapa/src/main/java/**/*.java",
                "tests/**/*.java")
            exclude { it.file.isFile && it.file.readText().contains("//?") }
        })
        palantirJavaFormat("2.80.0")
    }
}

stonecutter {
    parameters {
        if (eval(node.metadata.version, "<1.19.3")) {
            mapOf(
                "org.joml.Matrix4f" to "com.mojang.math.Matrix4f",
                "BlockPos.containing(" to "new BlockPos(",
                "BlockBehaviour.Properties.of()" to "BlockBehaviour.Properties.of(net.minecraft.world.level.material.Material.STONE)",
                ".last().pose().identity()" to ".last().pose().setIdentity()",
                "player.connection.isAcceptingMessages()" to "player.connection.connection.isConnected()",
                "entity.onGround()" to "entity.isOnGround()",
                "SoundEvent.createVariableRangeEvent(" to "new SoundEvent(",
                "net.irisshaders.iris.Iris" to "net.coderbot.iris.Iris",
                ".sendSuccess(() -> " to ".sendSuccess(",
                "guiGraphics.pose()" to "guiGraphics"
            ).forEach { (old, new) -> replacements.string { direction = true; replace(old, new) } }
            replacements.regex { direction = true; replace("\\bRegistries\\.(BLOCK|ITEM|MOB_EFFECT|CUSTOM_STAT)\\b", "Registry.$1_REGISTRY", "\\bRegistry\\.(BLOCK|ITEM|MOB_EFFECT|CUSTOM_STAT)_REGISTRY\\b", "Registries.$1") }
            replacements.regex { direction = true; replace("\\b(player|serverPlayer|localPlayer|self|entity|_entity|mob|puller)\\.level\\(\\)", "$1.level", "\\b(player|serverPlayer|localPlayer|self|entity|_entity|mob|puller)\\.level\\b", "$1.level()") }
            replacements.regex { direction = true; replace("\\bAbstractSignEditScreen\\b", "SignEditScreen", "\\bSignEditScreen\\b", "AbstractSignEditScreen") }
        }
    }
}

stonecutter.parameters {
    if (eval(node.metadata.version, "<1.19")) {
        replacements.string { direction = true; replace("net.mehvahdjukaar.supplementaries.client.screens.SignPostScreen", "net.mehvahdjukaar.supplementaries.client.gui.SignPostGui") }
        replacements.string { direction = true; replace("SignPostScreen", "SignPostGui") }
    }
}
