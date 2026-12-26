import java.util.Properties

plugins { id("net.rasanovum.rosetta.pack-metadata"); id("net.neoforged.moddev.legacyforge"); `maven-publish`; `java-library` }

val target = Properties().apply { rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load) }
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
apply(from = rootProject.file("artifacts/cartography/common.gradle.kts"))

legacyForge {
    version = "${prop("deps.minecraft")}-${prop("deps.forge_version")}"
    parchment { minecraftVersion = prop("deps.minecraft"); mappingsVersion = prop("deps.parchment") }
    mods { register("cartography") { sourceSet(sourceSets.main.get()) } }
}
mixin {
    add(sourceSets.main.get(), "cartography.refmap.json")
    config("cartography.mixins.json")
}

dependencies {
    modApi("net.rasanovum.rosetta:rosetta-${project.name}:${prop("deps.rosetta")}")
    modApi("net.rasanovum.rosetta:rosetta-networking-${project.name}:${prop("deps.rosetta")}")
    annotationProcessor("org.spongepowered:mixin:0.8.5:processor")
}

tasks.jar { manifest.attributes["MixinConfigs"] = "cartography.mixins.json" }
