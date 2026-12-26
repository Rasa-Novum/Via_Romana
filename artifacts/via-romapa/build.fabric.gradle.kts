import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("fabric-loom"); `maven-publish`; `java-library` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
val modern = prop("deps.minecraft").startsWith("26.")
apply(from = rootProject.file("artifacts/via-romapa/common.gradle.kts"))

loom { if (modern) enableTransitiveAccessWideners = false }

dependencies {
    minecraft("com.mojang:minecraft:${prop("deps.minecraft")}")
    if (!modern) "mappings"(loom.officialMojangMappings())
    if (modern) implementation(project(":cartography:${project.name}"))
    else implementation(project(path = ":cartography:${project.name}", configuration = "namedElements"))
    val modDep = if (modern) "api" else "modApi"
    modDep("net.fabricmc:fabric-loader:${prop("deps.fabric_loader")}")
    modDep("net.fabricmc.fabric-api:fabric-api:${prop("deps.fabric_api")}")
    modDep("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-config-${project.name}:${prop("deps.rosetta_config")}")
}
