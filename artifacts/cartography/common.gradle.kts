import java.util.Properties
import org.gradle.api.plugins.JavaPluginExtension

val target = Properties().apply {
    rootProject.file("versions/${project.name}/gradle.properties").inputStream().use(::load)
}
fun prop(key: String): String = target.getProperty(key) ?: rootProject.property(key).toString()
val loader = project.name.substringAfterLast('-')
apply(from = rootProject.file("gradle/library-common.gradle.kts"))
configure<JavaPluginExtension> {
    sourceSets.named("test") { compileClasspath += sourceSets.getByName("main").compileClasspath }
}
tasks.named<Test>("test") {
    enabled = false
    dependsOn("compileTestJava")
}
extra["rosetta.shaders.minecraft"] = prop("deps.minecraft")
extra["rosetta.shaders.manifest"] = "artifacts/cartography/shaders.json"
if (loader == "forge" || (loader == "neoforge" && prop("deps.minecraft") == "1.21.1")) {
    extra["rosetta.shaders.legacyNamespace"] = "cartography"
}
apply(plugin = "net.rasanovum.rosetta.shaders")
tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE.md")) { rename { "LICENSE-cartography" } }
}

dependencies {
    "implementation"("com.h2database:h2-mvstore:2.3.232")
}
