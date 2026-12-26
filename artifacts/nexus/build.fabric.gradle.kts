import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("fabric-loom"); `maven-publish` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
val modern = prop("deps.minecraft").startsWith("26.")
apply(from = rootProject.file("artifacts/nexus/common.gradle.kts"))

loom { if (modern) enableTransitiveAccessWideners = false }

dependencies {
    minecraft("com.mojang:minecraft:${prop("deps.minecraft")}")
    if (!modern) "mappings"(loom.officialMojangMappings())
    val modDep = if (modern) "implementation" else "modImplementation"
    modDep("net.fabricmc:fabric-loader:${prop("deps.fabric_loader")}")
    modDep("net.fabricmc.fabric-api:fabric-api:${prop("deps.fabric_api")}")
    modDep("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    modDep("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${prop("deps.rosetta")}")
}
