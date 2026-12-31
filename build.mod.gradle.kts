import net.fabricmc.loom.api.LoomGradleExtensionAPI
import net.neoforged.moddevgradle.dsl.ModDevExtension

plugins {
    id("net.rasanovum.rosetta.mod")
    id("net.rasanovum.rosetta.data")
}

apply(from = rootProject.file("gradle/candlelit-runtime.gradle.kts"))

repositories {
    maven("https://api.modrinth.com/maven") { content { includeGroup("maven.modrinth") } }
    if (!rosetta.fabric) maven("https://maven.su5ed.dev/releases")
    maven("https://repo.sleeping.town/")
    maven("https://maven.terraformersmc.com/")
    maven("https://maven.shedaniel.me/")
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
    if (!rosetta.fabric) maven("https://maven.sinytra.org/releases")
}

val supplementaries = rosetta.optional("deps.supplementaries")
val xaero = rosetta.optional("deps.xaeroworldmap")
val journeyMap = rosetta.optional("deps.journeymap-api")
val editSign = rosetta.optional("deps.editsign")
val legacyForge = rosetta.forge && stonecutter.eval(stonecutter.current.version, "<1.20")

rosetta {
    runs(data = true)
    modules("core", "config", "networking", "attachments", "resources", "resources-sync")
    bundleProjects("nexus", "cartography")
    bundleJava(required("deps.mvstore"))
    if (!forge) shaders("shaders.json")
    forgeMixins("via_romana.mixins.json", "via_romana_xaero.mixins.json", "via_romana_supplementaries.mixins.json")
    publishing(beta = true, modrinth = listOfNotNull(editSign?.let { "editsign" }), curseforge = listOfNotNull(editSign?.let { "edit-sign" }))

    journeyMap?.let { compileOnly("info.journeymap:${required("deps.journeymap-api-artifact")}:$it") }
    xaero?.let {
        val artifact = optional("deps.xaeroworldmap_artifact") ?: "xaeroworldmap-$loader-$minecraft"
        compileOnly("xaero.map:$artifact:$it" + if (forge) ":dev" else "")
    }
    supplementaries?.let { compileOnly("maven.modrinth:supplementaries:$it") }
    if (!forge) optional("deps.surveyor")?.let { compileOnly("folk.sisby:surveyor:$it") }
    for (mod in listOf("niftycarts", "forge-config-api-port", "sodium", "iris", "oculus")) {
        optional("deps.$mod")?.let { compileOnly("maven.modrinth:$mod:$it") }
    }
    optional("deps.astikorcarts-redux")?.let {
        val carts = if (legacyForge) "astikorcarts" else "astikorcarts-redux"
        compileOnly("maven.modrinth:$carts:$it")
    }
    optional("deps.spark")?.let { runtimeOnly("maven.modrinth:spark:$it") }
    editSign?.let { runtimeOnly("maven.modrinth:editsign:$it") }
    if (legacyForge) bundleJava("org.joml:joml:1.10.5")

    if (optional("deps.minecraft_range") == null && !forge) metadata["mc"] = if (fabric) ">=$minecraft" else "[$minecraft,)"
    metadata["editSignDependency"] = editSign?.let {
        """
        [[dependencies.$modId]]
        modId = "editsign"
        mandatory = true
        versionRange = "[${it.substringAfterLast('-')},)"
        ordering = "NONE"
        side = "BOTH"
        """.trimIndent()
    } ?: ""
    metadata["supplementariesMixin"] = if (supplementaries != null) """
        [[mixins]]
        config = "via_romana_supplementaries.mixins.json"
    """.trimIndent() else ""
}

dependencies {
    implementation("com.google.code.gson:gson:2.10.1")
}

if (rosetta.fabric && providers.gradleProperty("jfr").isPresent) {
    configure<LoomGradleExtensionAPI> {
        runs.named("client") {
            val captures = rootProject.file(".gradle/map-captures").apply { mkdirs() }
            // Relative paths avoid quoting problems in Loom's JVM argument file on Windows.
            val output = captures.relativeTo(project.file("run/client")).invariantSeparatorsPath
            vmArg("-XX:StartFlightRecording=name=ViaRomana,settings=profile,dumponexit=true,filename=$output/${project.name}-%p-%t.jfr")
        }
    }
}
if (rosetta.forge) {
    configure<ModDevExtension> {
        runs.configureEach {
            systemProperty("forge.logging.markers", "REGISTRIES")
            systemProperty("forge.logging.console.level", "debug")
        }
    }
    val runtime = rootProject.file("libs/runtime/${project.name}")
    repositories.exclusiveContent {
        forRepository {
            repositories.flatDir {
                name = "localRuntimeMods"
                dirs(runtime)
            }
        }
        filter { includeGroup("local.runtime") }
    }
    runtime.listFiles().orEmpty().filter { it.isFile && it.extension == "jar" }.forEach {
        rosetta.runtimeOnly("local.runtime:${it.nameWithoutExtension}:local")
    }
}

tasks.withType<JavaCompile>().configureEach {
    if (rosetta.fabric) options.compilerArgs.addAll(listOf("-Xmaxerrs", "3000"))
    else exclude("**/integration/surveyor/**")
    if (journeyMap == null) exclude("**/client/integration/journeymap/**")
    if (xaero == null) exclude("**/client/integration/xaero/**", "**/mixins/client/xaero/**")
    if (supplementaries == null) exclude("**/mixins/client/TextHolderEditScreenMixin.java")
}

tasks.processResources {
    val fabric = rosetta.fabric
    val modern = rosetta.modern
    val javaVersion = rosetta.required("java_version")
    val hasJourneyMap = journeyMap != null
    val hasSupplementaries = supplementaries != null
    val hasXaero = xaero != null
    inputs.properties(mapOf("journeyMap" to hasJourneyMap, "xaero" to hasXaero, "supplementaries" to hasSupplementaries))
    if (!hasSupplementaries) exclude("via_romana_supplementaries.mixins.json")
    val outputDir = destinationDir
    doLast {
        if (fabric && (!hasJourneyMap || !hasSupplementaries)) {
            val manifest = outputDir.resolve("fabric.mod.json")
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(manifest) as MutableMap<String, Any?>
            if (!hasJourneyMap) (json["entrypoints"] as MutableMap<*, *>).remove("journeymap")
            if (!hasSupplementaries) (json["mixins"] as MutableList<*>).remove("via_romana_supplementaries.mixins.json")
            manifest.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
        }
        if (modern) outputDir.listFiles().orEmpty().filter { it.name.endsWith(".mixins.json") }.forEach { file ->
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(file) as MutableMap<String, Any?>
            json["compatibilityLevel"] = "JAVA_$javaVersion"
            if (!hasXaero) (json["client"] as? MutableList<*>)?.remove("XaeroWorldMapMixin")
            file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
        }
    }
}
