import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("net.neoforged.moddev.legacyforge"); `maven-publish` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
apply(from = rootProject.file("artifacts/nexus/common.gradle.kts"))

legacyForge {
    version = "${prop("deps.minecraft")}-${prop("deps.forge_version")}"
    parchment { minecraftVersion = prop("deps.minecraft"); mappingsVersion = prop("deps.parchment") }
    mods { register("nexus") { sourceSet(sourceSets.main.get()) } }
}

dependencies {
    modImplementation("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modImplementation("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    modImplementation("net.rasanovum.rosetta:rosetta-attachments-${project.name}:${prop("deps.rosetta")}")
}
