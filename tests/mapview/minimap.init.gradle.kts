import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.compile.JavaCompile

allprojects {
    if (path != ":1.21.1-fabric") return@allprojects
    pluginManager.withPlugin("java") {
        val main = extensions.getByType<SourceSetContainer>().getByName("main")
        val classes = layout.buildDirectory.dir("minimap-tests/classes")
        val compile = tasks.register<JavaCompile>("compileMinimapTests") {
            source(rootProject.file("tests/mapview/MinimapTest.java"))
            source(rootProject.file("tests/mapview/VectorGridTest.java"))
            source(rootProject.file("tests/mapview/RenderHeightTest.java"))
            classpath = main.compileClasspath + files(main.output)
            destinationDirectory.set(classes)
            options.release.set(21)
            dependsOn(tasks.named("classes"))
        }
        tasks.register<JavaExec>("minimapTests") {
            dependsOn(compile)
            classpath = main.runtimeClasspath + files(classes)
            mainClass.set("net.rasanovum.viaromana.client.map.MinimapTest")
        }
        tasks.register<JavaExec>("renderHeightTests") {
            dependsOn(compile)
            classpath = main.runtimeClasspath + files(classes)
            mainClass.set("RenderHeightTest")
        }
    }
}
