// gradlew :26.4-fabric:checkCommands :26.4-neoforge:checkCommands -I tests/command/commands.init.gradle.kts
import org.gradle.api.tasks.SourceSetContainer

allprojects {
    if (path !in setOf(":26.4-fabric", ":26.4-neoforge")) return@allprojects
    pluginManager.withPlugin("java") {
        val main = extensions.getByType<SourceSetContainer>().getByName("main")
        val classes = layout.buildDirectory.dir("command-tests")
        val compile = tasks.register<JavaCompile>("compileCommandTests") {
            dependsOn("classes")
            source(rootProject.file("tests/command/CommandArgumentsTest.java"))
            classpath = main.compileClasspath + main.output
            destinationDirectory.set(classes)
            options.release.set(25)
        }
        tasks.register<JavaExec>("checkCommands") {
            dependsOn(compile)
            classpath = main.runtimeClasspath + files(classes)
            mainClass.set("CommandArgumentsTest")
            enableAssertions = true
        }
    }
}
