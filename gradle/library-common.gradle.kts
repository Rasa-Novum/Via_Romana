import java.util.Properties
import org.gradle.api.plugins.BasePluginExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.publish.PublishingExtension
import org.gradle.language.jvm.tasks.ProcessResources

val target = Properties().apply {
    rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load)
}
val moduleProperties = Properties().apply {
    project.parent!!.file("gradle.properties").inputStream().use(::load)
}
fun prop(key: String): String = target.getProperty(key) ?: moduleProperties.getProperty(key) ?: rootProject.property(key).toString()
val module = project.parent!!.name
val artifactName = "$module-${project.name}"
val loader = project.name.substringAfterLast('-')
val targetJava = prop("java_version").toInt()

group = "net.rasanovum.${module.replace("-", "")}"
version = "0.1.0"
configure<BasePluginExtension> { archivesName = artifactName }
if (loader != "fabric" && module != "via-romapa") {
    // JarJar takes its coordinates from the selected variant, not the Maven publication.
    configurations.consumable("bundledJar") {
        val runtime = if (loader == "forge") "reobfRuntimeElements" else "runtimeElements"
        extendsFrom(configurations.getByName(runtime))
        attributes.attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        outgoing.capability("$group:$artifactName:$version")
    }
}
apply(from = rootProject.file("gradle/rosetta-repositories.gradle.kts"))
repositories {
    mavenCentral()
    maven("https://maven.parchmentmc.org")
}
configure<JavaPluginExtension> {
    toolchain.languageVersion.set(JavaLanguageVersion.of(targetJava))
    withSourcesJar()
    if (loader == "forge") {
        sourceSets.named("main") { resources.srcDir(project.parent!!.file("src/forge/resources")) }
    }
}
tasks.withType<JavaCompile>().configureEach {
    options.release.set(targetJava)
    options.encoding = "UTF-8"
}
tasks.named<ProcessResources>("processResources") {
    val minecraftRange = target.getProperty("deps.minecraft_range")
        ?: if (loader == "neoforge") "[${prop("deps.minecraft")}]" else prop("deps.minecraft")
    val properties = mapOf(
        "version" to project.version,
        "mod_name" to prop("mod.name"),
        "description" to prop("mod.description"),
        "description_json" to groovy.json.JsonOutput.toJson(prop("mod.description")),
        "authors" to prop("mod.authors"),
        "contributors" to prop("mod.contributors"),
        "authors_json" to groovy.json.JsonOutput.toJson(prop("mod.authors").split(",").map { it.trim() }),
        "contributors_json" to groovy.json.JsonOutput.toJson(prop("mod.contributors").split(",").map { it.trim() }),
        "license" to prop("mod.license"),
        "homepage" to prop("mod.homepage"),
        "sources" to prop("mod.sources"),
        "issues" to prop("mod.issues"),
        "icon_property" to (if (project.name.substringBeforeLast('-') in setOf("26.2", "26.3")) "iconFile" else "logoFile"),
        "minecraft" to minecraftRange,
        "java" to targetJava,
        "pack_format_fields" to project.extra["rosetta.packFormatFields"],
        "forgeLoader" to (target.getProperty("deps.forge_version")?.substringBefore(".") ?: "47"),
        "rosetta" to prop("deps.rosetta"),
        "rosetta_config" to prop("deps.rosetta_config"),
    )
    inputs.properties(properties)
    filesMatching(listOf("fabric.mod.json", "META-INF/mods.toml", "META-INF/neoforge.mods.toml", "$module.mixins.json", "pack.mcmeta")) {
        expand(properties)
    }
    if (loader != "fabric") exclude("fabric.mod.json")
    if (loader != "forge") exclude("META-INF/mods.toml")
    if (loader != "neoforge") exclude("META-INF/neoforge.mods.toml")
}
configure<PublishingExtension> {
    publications.create<MavenPublication>("library") {
        artifactId = artifactName
        from(components["java"])
    }
}
