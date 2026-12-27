import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    id("net.neoforged.moddev.legacyforge")
    id("me.modmuss50.mod-publish-plugin")
}

apply(from = rootProject.file("gradle/rosetta-repositories.gradle.kts"))
apply(from = rootProject.file("gradle/candlelit-runtime.gradle.kts"))

val needsEditSign = stonecutter.eval(property("deps.minecraft").toString(), "<1.20")

version = "${property("mod.version")}+${property("deps.minecraft")}-forge"
base.archivesName = property("mod.id") as String

legacyForge {
    version = "${property("deps.minecraft")}-${property("deps.forge_version")}"

    parchment {
        minecraftVersion = property("deps.minecraft") as String
        mappingsVersion = property("deps.parchment") as String
    }

    runs {
        register("client") {
            client()
            gameDirectory.set(file("run/client"))
            systemProperty("forge.logging.markers", "REGISTRIES")
            systemProperty("forge.logging.console.level", "debug")
        }

        register("server") {
            server()
            gameDirectory.set(file("run/server"))
            systemProperty("forge.logging.markers", "REGISTRIES")
            systemProperty("forge.logging.console.level", "debug")
        }

        register("data") {
            data()
            gameDirectory.set(file("run/data"))
            systemProperty("forge.logging.markers", "REGISTRIES")
            systemProperty("forge.logging.console.level", "debug")
            programArguments.addAll("--mod", property("mod.id") as String, "--all", "--output", file("src/generated/resources/").absolutePath, "--existing", file("src/main/resources/").absolutePath)
        }
    }

    mods {
        register(property("mod.id") as String) {
            sourceSet(sourceSets.main.get())
        }
    }
}

mixin {
    add(sourceSets.main.get(), "via_romana.refmap.json")
    config("via_romana.mixins.json")
    config("via_romana_supplementaries.mixins.json")
}

repositories {
    maven("https://api.modrinth.com/maven") {
        content { includeGroup("maven.modrinth") }
    }
    exclusiveContent {
        forRepository {
            flatDir {
                name = "localRuntimeMods"
                dirs(rootProject.file("libs/runtime/${project.name}"))
            }
        }
        filter { includeGroup("local.runtime") }
    }
    maven("https://maven.su5ed.dev/releases")
    maven("https://repo.sleeping.town/")
    maven("https://maven.terraformersmc.com/")
    maven("https://maven.shedaniel.me/")
    maven("https://maven.parchmentmc.org")
    maven("https://modmaven.k-4u.nl/")
    exclusiveContent {
        forRepository { maven("https://jm.gserv.me/repository/maven-public/") }
        filter { includeGroup("info.journeymap") }
    }
    exclusiveContent {
        forRepository { maven("https://chocolateminecraft.com/maven") }
        filter { includeGroupByRegex("xaero\\..*") }
    }
    maven("https://cursemaven.com")
    maven("https://maven.sinytra.org/releases")
    mavenCentral()
}


dependencies {
    val resourcesVersion = property("deps.rosetta_resources") as String
    val resourcesDependency = "net.rasanovum.rosetta:rosetta-resources-${property("deps.minecraft")}-${property("deps.loader")}:$resourcesVersion"
    val resourcesSyncDependency = "net.rasanovum.rosetta:rosetta-resources-sync-${project.name}:$resourcesVersion"
    val rosettaDependency = "net.rasanovum.rosetta:rosetta-${property("deps.minecraft")}-${property("deps.loader")}:${property("deps.rosetta")}"
    val rosettaConfigDependency = "net.rasanovum.rosetta:rosetta-config-${property("deps.minecraft")}-${property("deps.loader")}:${property("deps.rosetta_config")}"

    jarJar(modImplementation(rosettaDependency)!!)
    jarJar(modImplementation(rosettaConfigDependency)!!)
    modImplementation("net.rasanovum.rosetta:midnightlib-${project.name}:${property("deps.rosetta_config")}")
    jarJar(modImplementation("net.rasanovum.rosetta:rosetta-networking-${project.name}:${property("deps.rosetta")}")!!)
    jarJar(modImplementation("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${property("deps.rosetta")}")!!)

    rootProject.file("libs/runtime/${project.name}").listFiles().orEmpty()
        .filter { it.isFile && it.extension == "jar" }
        .forEach { modRuntimeOnly("local.runtime:${it.nameWithoutExtension}:local") }

    if (stonecutter.eval(property("deps.minecraft").toString(), "<1.20")) {
        jarJar(implementation("org.joml:joml:1.10.5")!!)
        add("additionalRuntimeClasspath", "org.joml:joml:1.10.5")
    }
    if (needsEditSign) {
        modRuntimeOnly("maven.modrinth:editsign:${property("deps.editsign")}")
    }

    jarJar(modImplementation(resourcesDependency)!!)
    jarJar(modImplementation(resourcesSyncDependency)!!)

    modCompileOnly("info.journeymap:${property("deps.journeymap-api-artifact")}:${property("deps.journeymap-api")}")
    modCompileOnly("xaero.map:xaeroworldmap-forge-${property("deps.minecraft")}:${property("deps.xaeroworldmap")}:dev")

    val cartsProject = if (stonecutter.eval(property("deps.minecraft").toString(), "<1.20")) "astikorcarts" else "astikorcarts-redux"
    modCompileOnly("maven.modrinth:$cartsProject:${property("deps.astikorcarts-redux")}")

    modCompileOnly("maven.modrinth:supplementaries:${property("deps.supplementaries")}")
    modCompileOnly("maven.modrinth:oculus:${property("deps.oculus")}")

    implementation("com.google.code.gson:gson:2.10.1")

    annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
}

apply(from = rootProject.file("gradle/bundled-libraries.gradle.kts"))

tasks.named<ProcessResources>("processResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    val props = mapOf(
        "version" to project.version,
        "mc" to project.property("deps.minecraft"),
        "modName" to project.property("mod.name"),
        "modId" to project.property("mod.id"),
        "modDescription" to project.property("mod.description"),
        "authors" to project.property("mod.authors"),
        "contributors" to project.property("mod.contributors"),
        "license" to project.property("mod.license"),
        "homepage" to project.property("mod.homepage"),
        "issues" to project.property("mod.issues"),
        "sources" to project.property("mod.sources"),
        "forge" to project.property("deps.forge_version"),
        "forgeLoader" to project.property("deps.forge_version").toString().substringBefore("."),
        "forgeFapi" to project.property("deps.fabric_api"),

        "rosetta" to project.property("deps.rosetta"),
        "rosetta_config" to project.property("deps.rosetta_config"),
        "rosetta_resources" to project.property("deps.rosetta_resources"),
        "editSignDependency" to if (needsEditSign) """
            [[dependencies.${project.property("mod.id")}]]
            modId = "editsign"
            mandatory = true
            versionRange = "[${project.property("deps.editsign").toString().substringAfterLast('-')},)"
            ordering = "NONE"
            side = "BOTH"
        """.trimIndent() else "",
    )

    inputs.properties(props)

    filesMatching("META-INF/mods.toml") {
        expand(props)
    }

    exclude("**/fabric.mod.json", "**/*.accesswidener", "**/neoforge.mods.toml")
}

stonecutter {
    val loaderClientField = "@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)"
    val stringReplacements = mapOf(
        "@net.neoforged.api.distmarker.OnlyIn(net.neoforged.api.distmarker.Dist.CLIENT)" to loaderClientField,
        "@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)" to loaderClientField
    )

    stringReplacements.forEach { (from, to) ->
        replacements.string {
            direction = true
            replace(from, to)
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    val javaVersion = project.property("java_version").toString().toInt()
    options.release.set(javaVersion)
    
    exclude("**/integration/surveyor/**")
}

java {
    withSourcesJar()
    val javaVersion = project.property("java_version").toString().toInt()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
}

tasks.jar {
    manifest {
        attributes("MixinConfigs" to "via_romana.mixins.json,via_romana_xaero.mixins.json,via_romana_supplementaries.mixins.json")
    }
}

publishMods {
    file = tasks.named<Jar>("reobfJar").flatMap { it.archiveFile }
    changelog = rootProject.file("CHANGELOG.md").takeIf { it.exists() }?.readText() ?: "No changelog provided"
    type = BETA
    modLoaders.add("forge")
    
    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = property("publish.modrinth") as String
        minecraftVersions.add(property("deps.minecraft") as String)

        if (needsEditSign) requires { slug = "editsign" }
    }
    
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = property("publish.curseforge") as String
        minecraftVersions.add(property("deps.minecraft") as String)

        clientRequired = true
        serverRequired = true

        if (needsEditSign) requires { slug = "edit-sign" }
    }
}

apply(from = rootProject.file("gradle/pack-metadata.gradle.kts"))

tasks.named("publishModrinth") {
    dependsOn("reobfJar")
}

tasks.named("publishCurseforge") {
    dependsOn("reobfJar")
}

tasks.named("publishMods") {
    dependsOn("reobfJar")
}
