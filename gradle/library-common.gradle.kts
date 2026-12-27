import java.util.Properties
import org.gradle.api.plugins.BasePluginExtension
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.tasks.bundling.AbstractArchiveTask
import org.gradle.api.tasks.bundling.Jar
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

val moduleKey = module.replace("-", "_")
group = "net.rasanovum.${module.replace("-", "")}"
version = providers.gradleProperty("${moduleKey}_version").orNull
    ?: moduleProperties.getProperty("mod.version")
    ?: "0.1.0"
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
val isLegacyFabric = loader == "fabric" && !prop("deps.minecraft").startsWith("26.")

configure<PublishingExtension> {
    repositories {
        maven {
            name = "local"
            url = rootProject.layout.buildDirectory.dir("maven-repository").get().asFile.toURI()
        }
    }
    val libraryPublication = publications.create<MavenPublication>("library") {
        groupId = project.group.toString()
        artifactId = artifactName
        version = project.version.toString()

        pom.withXml {
            val dependencies = asNode().appendNode("dependencies")
            fun dependency(group: String, artifact: String, version: String, scope: String = "compile") {
                val node = dependencies.appendNode("dependency")
                node.appendNode("groupId", group)
                node.appendNode("artifactId", artifact)
                node.appendNode("version", version)
                node.appendNode("scope", scope)
            }
            dependency("net.rasanovum.rosetta", "rosetta-${project.name}", prop("deps.rosetta"))
            dependency("net.rasanovum.rosetta", "rosetta-networking-${project.name}", prop("deps.rosetta"))
            when (module) {
                "cartography" -> {
                    dependency("com.h2database", "h2-mvstore", "2.3.232", scope = "runtime")
                }
                "nexus" -> {
                    dependency("net.rasanovum.rosetta", "rosetta-attachments-${project.name}", prop("deps.rosetta"))
                }
                "via-romapa" -> {
                    val cartographyVersion = providers.gradleProperty("cartography_version").orNull
                        ?: Properties().apply {
                            rootProject.file("artifacts/cartography/gradle.properties").inputStream().use(::load)
                        }.getProperty("mod.version", "0.1.0")
                    dependency("net.rasanovum.cartography", "cartography-${project.name}", cartographyVersion)
                    dependency("net.rasanovum.rosetta", "rosetta-config-${project.name}", prop("deps.rosetta_config"))
                }
            }
        }
        pom {
            name = "${prop("mod.name")} (${project.name})"
            description = prop("mod.description")
            url = "https://github.com/Rasa-Novum/Via_Romana"
            developers {
                prop("mod.authors").split(",").forEach { author ->
                    developer { name = author.trim() }
                }
            }
            licenses {
                license {
                    name = prop("mod.license")
                    url = "https://github.com/Rasa-Novum/Via_Romana/blob/main/LICENSE.md"
                }
            }
            scm {
                connection = "scm:git:https://github.com/Rasa-Novum/Via_Romana.git"
                developerConnection = "scm:git:ssh://github.com/Rasa-Novum/Via_Romana.git"
                url = "https://github.com/Rasa-Novum/Via_Romana"
            }
        }
    }
    afterEvaluate {
        val modJar = when {
            isLegacyFabric -> tasks.named<AbstractArchiveTask>("remapJar")
            loader == "forge" -> tasks.named<AbstractArchiveTask>("reobfJar")
            else -> tasks.named<Jar>("jar")
        }
        val sourcesJar = if (isLegacyFabric) {
            tasks.named<AbstractArchiveTask>("remapSourcesJar")
        } else {
            tasks.named<Jar>("sourcesJar")
        }
        libraryPublication.artifact(modJar) {
            classifier = null
        }
        libraryPublication.artifact(sourcesJar) {
            classifier = "sources"
        }
    }
}
