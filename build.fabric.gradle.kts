import net.fabricmc.loom.task.RemapJarTask
import org.gradle.language.jvm.tasks.ProcessResources

plugins {
    id("fabric-loom")
    id("me.modmuss50.mod-publish-plugin")
}

apply(from = rootProject.file("gradle/rosetta-repositories.gradle.kts"))
apply(from = rootProject.file("gradle/candlelit-runtime.gradle.kts"))

version = "${property("mod.version")}+${property("deps.minecraft")}-fabric"
base.archivesName = property("mod.id") as String

fun optionalDep(key: String): String? = (findProperty(key) as? String)?.takeUnless { it == "[VERSIONED]" }

val isModern = stonecutter.eval(stonecutter.current.version, ">=26.1")
val javaVersion = property("java_version").toString().toInt()

loom {
    if (isModern) {
        enableTransitiveAccessWideners = false
    }

    runs {
        all {
            vmArg("-Dsodium.checks.issue2561=false")
        }
        named("client") {
            runDir("run/client")
            programArg("--username=Dev")
            if (providers.gradleProperty("jfr").isPresent) {
                val captures = rootProject.file(".gradle/map-captures").apply { mkdirs() }
                // Relative paths avoid quoting problems in Loom's JVM argument file on Windows.
                val output = captures.relativeTo(project.file("run/client")).invariantSeparatorsPath
                vmArg("-XX:StartFlightRecording=name=ViaRomana,settings=profile,dumponexit=true,filename=$output/${project.name}-%p-%t.jfr")
            }
        }
        named("server") {
            runDir("run/server")
        }
    }
}

repositories {
    maven("https://api.modrinth.com/maven") {
        content { includeGroup("maven.modrinth") }
    }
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
    mavenCentral()
}

val modDep = if (isModern) "implementation" else "modImplementation"
val modCompileDep = if (isModern) "compileOnly" else "modCompileOnly"
val modRuntimeDep = if (isModern) "runtimeOnly" else "modRuntimeOnly"

apply(from = rootProject.file("gradle/bundled-libraries.gradle.kts"))

dependencies {
    val resourcesVersion = property("deps.rosetta_resources") as String
    val resourcesDependency = "net.rasanovum.rosetta:rosetta-resources-${property("deps.minecraft")}-${property("deps.loader")}:$resourcesVersion"
    val resourcesSyncDependency = "net.rasanovum.rosetta:rosetta-resources-sync-${project.name}:$resourcesVersion"
    val rosettaDependency = "net.rasanovum.rosetta:rosetta-${property("deps.minecraft")}-${property("deps.loader")}:${property("deps.rosetta")}"
    val rosettaConfigDependency = "net.rasanovum.rosetta:rosetta-config-${property("deps.minecraft")}-${property("deps.loader")}:${property("deps.rosetta_config")}"

    minecraft("com.mojang:minecraft:${property("deps.minecraft")}")
    if (!isModern) "mappings"(loom.officialMojangMappings())

    modDep("net.fabricmc:fabric-loader:${property("deps.fabric_loader")}")
    modDep("net.fabricmc.fabric-api:fabric-api:${property("deps.fabric_api")}")
    modDep(rosettaDependency)
    if (!isModern) modRuntimeDep("me.lucko:fabric-permissions-api:0.3.1")
    modDep(rosettaConfigDependency)
    include(rosettaDependency)
    include(rosettaConfigDependency)
    modDep("net.rasanovum.rosetta:rosetta-networking-${project.name}:${property("deps.rosetta")}")
    include("net.rasanovum.rosetta:rosetta-networking-${project.name}:${property("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${property("deps.rosetta")}")
    include("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${property("deps.rosetta")}")

    modDep(resourcesDependency)
    include(resourcesDependency)
    modDep(resourcesSyncDependency)
    include(resourcesSyncDependency)

    optionalDep("deps.journeymap-api")?.let { modCompileDep("info.journeymap:${property("deps.journeymap-api-artifact")}:$it") }
    optionalDep("deps.xaeroworldmap")?.let {
        val artifact = optionalDep("deps.xaeroworldmap_artifact") ?: "xaeroworldmap-fabric-${property("deps.minecraft")}"
        modCompileDep("xaero.map:$artifact:$it")
    }
//    modCompileDep("xaero.minimap:xaerominimap-fabric-${property("deps.minecraft")}:${property("deps.xaerominimap")}")
    optionalDep("deps.surveyor")?.let { modCompileDep("folk.sisby:surveyor:$it") }

    optionalDep("deps.niftycarts")?.let { modCompileDep("maven.modrinth:niftycarts:$it") }
    optionalDep("deps.forge-config-api-port")?.let { modCompileDep("maven.modrinth:forge-config-api-port:$it") }

    optionalDep("deps.supplementaries")?.let { modCompileDep("maven.modrinth:supplementaries:$it") }

    optionalDep("deps.sodium")?.let { modCompileDep("maven.modrinth:sodium:$it") }
    optionalDep("deps.iris")?.let { modCompileDep("maven.modrinth:iris:$it") }

    modDep("com.google.code.gson:gson:2.10.1")

    optionalDep("deps.spark")?.let { modRuntimeDep("maven.modrinth:spark:$it") }
}

tasks.named<ProcessResources>("processResources") {
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE

    val props = mapOf(
        "version" to project.version,
        "mc" to (optionalDep("deps.minecraft_range") ?: ">=${project.property("deps.minecraft")}"),

        "modName" to project.property("mod.name"),
        "modId" to project.property("mod.id"),
        "modDescription" to project.property("mod.description"),
        "authors" to project.property("mod.authors"),
        "contributors" to project.property("mod.contributors"),
        "license" to project.property("mod.license"),
        "homepage" to project.property("mod.homepage"),
        "issues" to project.property("mod.issues"),
        "sources" to project.property("mod.sources"),

        "fl" to (optionalDep("deps.fabric_loader_min") ?: project.property("deps.fabric_loader")),
        "fapi" to (optionalDep("deps.fabric_api_min") ?: project.property("deps.fabric_api")),

        "rosetta_resources" to project.property("deps.rosetta_resources"),
        "rosetta" to project.property("deps.rosetta"),
        "rosetta_config" to project.property("deps.rosetta_config"),
    )

    inputs.properties(props)

    val hasJourneyMap = optionalDep("deps.journeymap-api") != null
    val hasSupplementaries = optionalDep("deps.supplementaries") != null
    inputs.property("hasJourneyMap", hasJourneyMap)
    inputs.property("hasSupplementaries", hasSupplementaries)
    filesMatching("fabric.mod.json") { expand(props) }
    if (!hasSupplementaries) exclude("via_romana_supplementaries.mixins.json")

    exclude("**/neoforge.mods.toml", "**/mods.toml")

    val droppedMixins = buildList {
        if (isModern && optionalDep("deps.xaeroworldmap") == null) add("XaeroWorldMapMixin")
    }
    val outputDir = destinationDir
    doLast {
        if (!hasJourneyMap || !hasSupplementaries) {
            val manifest = outputDir.resolve("fabric.mod.json")
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(manifest) as MutableMap<String, Any?>
            if (!hasJourneyMap) {
                @Suppress("UNCHECKED_CAST")
                (json["entrypoints"] as MutableMap<String, Any?>).remove("journeymap")
            }
            if (!hasSupplementaries) {
                @Suppress("UNCHECKED_CAST")
                (json["mixins"] as MutableList<String>).remove("via_romana_supplementaries.mixins.json")
            }
            manifest.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
        }
        fileTree(outputDir).matching { include("*.mixins.json") }.forEach { file ->
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(file) as MutableMap<String, Any?>
            json.remove("refmap")
            if (isModern) json["compatibilityLevel"] = "JAVA_25"
            listOf("client", "mixins", "server").forEach { key ->
                @Suppress("UNCHECKED_CAST")
                (json[key] as? MutableList<String>)?.removeAll(droppedMixins)
            }
            file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
        }
    }
}

stonecutter {
    val loaderClientField = "@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)"
    val stringReplacements = buildMap {
        put(
            "@net.minecraftforge.api.distmarker.OnlyIn(net.minecraftforge.api.distmarker.Dist.CLIENT)",
            loaderClientField
        )
        put(
            "@net.neoforged.api.distmarker.OnlyIn(net.neoforged.api.distmarker.Dist.CLIENT)",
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
    options.compilerArgs.addAll(listOf("-Xmaxerrs", "3000"))

    if (optionalDep("deps.journeymap-api") == null) exclude("**/client/integration/journeymap/**")
    if (optionalDep("deps.xaeroworldmap") == null) {
        exclude("**/client/integration/xaero/**")
        exclude("**/mixins/client/xaero/**")
    }
    if (optionalDep("deps.supplementaries") == null) exclude("**/mixins/client/TextHolderEditScreenMixin.java")
}


java {
    if (isModern) toolchain.languageVersion = JavaLanguageVersion.of(javaVersion)
    withSourcesJar()
    sourceCompatibility = JavaVersion.toVersion(javaVersion)
    targetCompatibility = JavaVersion.toVersion(javaVersion)
}

publishMods {
    file = if (isModern) tasks.jar.get().archiveFile else tasks.named<RemapJarTask>("remapJar").get().archiveFile
    changelog = rootProject.file("CHANGELOG.md").takeIf { it.exists() }?.readText() ?: "No changelog provided"
    type = STABLE
    modLoaders.add("fabric")
    
    modrinth {
        accessToken = providers.environmentVariable("MODRINTH_TOKEN")
        projectId = property("publish.modrinth") as String
        minecraftVersions.addAll((optionalDep("publish.minecraft_versions") ?: property("deps.minecraft").toString()).split(","))

        requires { slug = "fabric-api" }
    }
    
    curseforge {
        accessToken = providers.environmentVariable("CURSEFORGE_TOKEN")
        projectId = property("publish.curseforge") as String
        minecraftVersions.addAll((optionalDep("publish.minecraft_versions") ?: property("deps.minecraft").toString()).split(","))

        clientRequired = true
        serverRequired = true
        
        requires { slug = "fabric-api" }
    }
}

apply(from = rootProject.file("gradle/pack-metadata.gradle.kts"))

extra["rosetta.shaders.manifest"] = "shaders.json"
apply(plugin = "net.rasanovum.rosetta.shaders")
