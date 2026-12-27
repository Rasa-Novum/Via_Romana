import java.util.Properties
import org.gradle.language.jvm.tasks.ProcessResources

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("fabric-loom"); `maven-publish`; `java-library` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
val modern = prop("deps.minecraft").startsWith("26.")
apply(from = rootProject.file("artifacts/cartography/common.gradle.kts"))

loom { if (modern) enableTransitiveAccessWideners = false }

tasks.named<ProcessResources>("processResources") {
    val outputDir = destinationDir
    doLast {
        fileTree(outputDir).matching { include("*.mixins.json") }.forEach { file ->
            @Suppress("UNCHECKED_CAST")
            val json = groovy.json.JsonSlurper().parse(file) as MutableMap<String, Any?>
            if (json.remove("refmap") != null) {
                file.writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(json)))
            }
        }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:${prop("deps.minecraft")}")
    if (!modern) "mappings"(loom.officialMojangMappings())
    val modDep = if (modern) "api" else "modApi"
    modDep("net.fabricmc:fabric-loader:${prop("deps.fabric_loader")}")
    modDep("net.fabricmc.fabric-api:fabric-api:${prop("deps.fabric_api")}")
    modDep("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
}
