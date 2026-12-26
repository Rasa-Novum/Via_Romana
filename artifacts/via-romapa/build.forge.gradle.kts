import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("net.neoforged.moddev.legacyforge"); `maven-publish`; `java-library` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
apply(from = rootProject.file("artifacts/via-romapa/common.gradle.kts"))

legacyForge {
    version = "${prop("deps.minecraft")}-${prop("deps.forge_version")}"
    parchment { minecraftVersion = prop("deps.minecraft"); mappingsVersion = prop("deps.parchment") }
    mods { register("via_romapa") { sourceSet(sourceSets.main.get()) } }
}
dependencies {
    implementation(project(":cartography:${project.name}"))
    modApi("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modApi("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    modApi("net.rasanovum.rosetta:rosetta-config-${project.name}:${prop("deps.rosetta_config")}")
    modApi("net.rasanovum.rosetta:midnightlib-${project.name}:${prop("deps.rosetta_config")}")
}
