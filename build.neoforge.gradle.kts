import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    id("net.neoforged.moddev")
    id("me.modmuss50.mod-publish-plugin")
}

apply(from = rootProject.file("gradle/rosetta-repositories.gradle.kts"))
apply(from = rootProject.file("gradle/candlelit-runtime.gradle.kts"))

version = "${property("mod.version")}+${property("deps.minecraft")}-neoforge"
base.archivesName = property("mod.id") as String

// Optional deps are absent from a target's gradle.properties; root properties leave them as [VERSIONED]
fun optionalDep(key: String): String? = (findProperty(key) as? String)?.takeUnless { it == "[VERSIONED]" }

val isModern = stonecutter.eval(stonecutter.current.version, ">=26.1")
val javaVersion = property("java_version").toString().toInt()

neoForge {
    version = property("deps.neoforge_version") as String

    if (optionalDep("deps.parchment") != null) {
        parchment {
            minecraftVersion = property("deps.minecraft") as String
            mappingsVersion = property("deps.parchment") as String
        }
    }

    runs {
        register("client") {
            client()
            gameDirectory.set(file("run/client"))
        }
        register("server") {
            server()
            gameDirectory.set(file("run/server"))
        }
        register("data") {
            if (isModern) clientData() else data()
            gameDirectory.set(file("run/data"))
        }
    }

    mods {
        register(property("mod.id") as String) {
            sourceSet(sourceSets.main.get())
        }
    }
}

repositories {
    maven("https://api.modrinth.com/maven") {
        content { includeGroup("maven.modrinth") }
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

    jarJar(implementation(rosettaDependency)!!)
    jarJar(implementation(rosettaConfigDependency)!!)
    jarJar(implementation("net.rasanovum.rosetta:rosetta-networking-${project.name}:${property("deps.rosetta")}")!!)
    jarJar(implementation("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${property("deps.rosetta")}")!!)

    jarJar(implementation(resourcesDependency)!!)
    jarJar(implementation(resourcesSyncDependency)!!)

    // Only add optional integrations when the target defines a version.
    optionalDep("deps.journeymap-api")?.let { compileOnly("info.journeymap:${property("deps.journeymap-api-artifact")}:$it") }
    optionalDep("deps.xaeroworldmap")?.let {
        val artifact = optionalDep("deps.xaeroworldmap_artifact") ?: "xaeroworldmap-neoforge-${property("deps.minecraft")}"
        compileOnly("xaero.map:$artifact:$it")
    }
    optionalDep("deps.surveyor")?.let { compileOnly("folk.sisby:surveyor:$it") }

    optionalDep("deps.astikorcarts-redux")?.let { compileOnly("maven.modrinth:astikorcarts-redux:$it") }

    optionalDep("deps.supplementaries")?.let { compileOnly("maven.modrinth:supplementaries:$it") }
    optionalDep("deps.iris")?.let { compileOnly("maven.modrinth:iris:$it") }

    implementation("com.google.code.gson:gson:2.10.1")
}

apply(from = rootProject.file("gradle/bundled-libraries.gradle.kts"))

tasks.named<ProcessResources>("processResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    val hasSupplementaries = optionalDep("deps.supplementaries") != null
    if (!hasSupplementaries) exclude("via_romana_supplementaries.mixins.json")

    val props = mapOf(
        "version" to project.version,
        "icon_property" to (if (project.property("deps.minecraft").toString() in setOf("26.2", "26.3")) "iconFile" else "logoFile"),
        "mc" to (optionalDep("deps.minecraft_range") ?: "[${project.property("deps.minecraft")},)"),
        "modName" to project.property("mod.name"),
        "modId" to project.property("mod.id"),
        "modDescription" to project.property("mod.description"),
        "authors" to project.property("mod.authors"),
        "contributors" to project.property("mod.contributors"),
        "license" to project.property("mod.license"),
        "homepage" to project.property("mod.homepage"),
        "issues" to project.property("mod.issues"),
        "sources" to project.property("mod.sources"),
        "neoforge" to (optionalDep("deps.neoforge_min") ?: project.property("deps.neoforge_version")),
        "forgeFapi" to (optionalDep("deps.fabric_api") ?: ""),

        "rosetta" to project.property("deps.rosetta"),
        "rosetta_config" to project.property("deps.rosetta_config"),
        "rosetta_resources" to project.property("deps.rosetta_resources"),

        "supplementariesMixin" to if (hasSupplementaries) """
            [[mixins]]
            config = "via_romana_supplementaries.mixins.json"
        """.trimIndent() else "",
    )

    inputs.properties(props)

    filesMatching("META-INF/neoforge.mods.toml") {
        expand(props)
    }

    exclude("**/fabric.mod.json", "**/*.accesswidener", "**/mods.toml")

    // 26.1+: bump mixin compatibility and drop mixins whose integration can't compile
    if (isModern) {
        val droppedMixins = buildList {
            if (optionalDep("deps.xaeroworldmap") == null) add("XaeroWorldMapMixin")
        }
        val outputDir = destinationDir
        doLast {
            fileTree(outputDir).matching { include("*.mixins.json") }.forEach { file ->
                @Suppress("UNCHECKED_CAST")
                val json = groovy.json.JsonSlurper().parse(file) as MutableMap<String, Any?>
                json["compatibilityLevel"] = "JAVA_25"
                listOf("client", "mixins", "server").forEach { key ->
                    @Suppress("UNCHECKED_CAST")
                    (json[key] as? MutableList<String>)?.removeAll(droppedMixins)
                }
                file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
            }
        }
    }
}

stonecutter {
    val loaderClientField = if (isModern) "@net.rasanovum.viaromana.util.ClientOnlyMarker" else "@net.neoforged.api.distmarker.OnlyIn(net.neoforged.api.distmarker.Dist.CLIENT)"
    val stringReplacements = buildMap {
        put(
            "@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)",
            loaderClientField
        )
        put(
            "@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)",
            loaderClientField
        )
        if (isModern) {
            put(
                "onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
                "updatePOIOnBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V"
            )
        }
    }

    stringReplacements.forEach { (from, to) ->
        replacements.string {
            direction = true
            replace(from, to)
        }
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)

    exclude("**/integration/surveyor/**")

    // Integrations without a dependency version for this target cannot compile
    if (optionalDep("deps.journeymap-api") == null) exclude("**/client/integration/journeymap/**")
    if (optionalDep("deps.xaeroworldmap") == null) {
        exclude("**/client/integration/xaero/**")
        exclude("**/mixins/client/xaero/**")
    }
    if (optionalDep("deps.supplementaries") == null) exclude("**/mixins/client/TextHolderEditScreenMixin.java")
}

java {
    // Java 25 for 26.1+; legacy targets keep compiling on the Gradle JVM
    if (isModern) toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
    withSourcesJar()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
}

publishMods {
    file = tasks.jar.get().archiveFile
    changelog = rootProject.file("CHANGELOG.md").takeIf { it.exists() }?.readText() ?: "No changelog provided"
    type = STABLE
    modLoaders.add("neoforge")
    
    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = property("publish.modrinth") as String
        minecraftVersions.addAll((optionalDep("publish.minecraft_versions") ?: property("deps.minecraft").toString()).split(","))
    }
    
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = property("publish.curseforge") as String
        minecraftVersions.addAll((optionalDep("publish.minecraft_versions") ?: property("deps.minecraft").toString()).split(","))

        clientRequired = true
        serverRequired = true
    }
}

apply(from = rootProject.file("gradle/pack-metadata.gradle.kts"))

extra["rosetta.shaders.manifest"] = "shaders.json"
apply(plugin = "net.rasanovum.rosetta.shaders")
