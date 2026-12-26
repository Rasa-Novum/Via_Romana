import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("net.neoforged.moddev"); `maven-publish`; `java-library` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
apply(from = rootProject.file("artifacts/via-romapa/common.gradle.kts"))

neoForge {
    version = prop("deps.neoforge_version")
    if (target.getProperty("deps.parchment") != null) {
        parchment { minecraftVersion = prop("deps.minecraft"); mappingsVersion = prop("deps.parchment") }
    }
    mods { register("via_romapa") { sourceSet(sourceSets.main.get()) } }
}

dependencies {
    implementation(project(":cartography:${project.name}"))
    api("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    api("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    api("net.rasanovum.rosetta:rosetta-config-${project.name}:${prop("deps.rosetta_config")}")
}
