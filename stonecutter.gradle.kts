import java.util.Properties
import net.rasanovum.rosetta.gradle.rosettaPublishing

plugins {
    id("dev.kikugie.stonecutter")
    id("net.rasanovum.rosetta.stonecutter")
    id("net.rasanovum.rosetta.shaders") apply false
    id("net.rasanovum.rosetta.data") apply false
    id("com.diffplug.spotless") version "8.10.2"
    id("co.uzzu.dotenv.gradle") version "4.0.0"
    id("fabric-loom") version "1.19.7" apply false
    id("net.neoforged.moddev") version "2.0.147" apply false
    id("net.neoforged.moddev.legacyforge") version "2.0.147" apply false
    id("me.modmuss50.mod-publish-plugin") version "0.8.+" apply false
}

stonecutter.active("1.21.1-fabric")
rosettaStonecutter {
    profiles.set(setOf("common", "legacy1192Registries", "widgets", "rendering", "clientAnnotations", "vanillaPackages", "guiMethods"))
    modernClientAnnotation.set("@net.rasanovum.viaromana.util.ClientOnlyMarker")
}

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
}

rosettaPublishing("cartography", "nexus")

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
    description = "Run Checkstyle on Cartography production Java sources."
    classpath = checkstyleClasspath
    mainClass.set("com.puppycrawl.tools.checkstyle.Main")
    args(
        "-c", rootProject.file("config/checkstyle/checkstyle.xml").absolutePath,
        rootProject.file("artifacts/cartography/src/main/java").absolutePath
    )
}

spotless {
    java {
        target(fileTree(rootDir) {
            include("src/*/java/**/*.java", "artifacts/nexus/src/*/java/**/*.java",
                "artifacts/nexus/core/src/*/java/**/*.java", "artifacts/cartography/src/*/java/**/*.java",
                "tests/**/*.java")
            exclude { it.file.isFile && it.file.readText().contains("//?") }
        })
        eclipse("4.40").configFile(rootProject.file("config/spotless/eclipse-java.xml"))
    }
}

subprojects {
    tasks.configureEach {
        if (name == "check" || name.startsWith("publish")) dependsOn(":spotlessCheck")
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
