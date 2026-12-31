// Run with JDK 21: gradlew :1.21.1-fabric:chunkGenerationStatus --init-script tests/mapview/chunk-generation-status.init.gradle.kts
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.compile.JavaCompile

allprojects {
    if (path != ":1.21.1-fabric") {
        return@allprojects
    }

    pluginManager.withPlugin("java") {
        val sourceSets = extensions.getByType<SourceSetContainer>()
        val main = sourceSets.getByName("main")
        val testSource = rootProject.file("tests/mapview/ChunkGenerationStatusTest.java")
        val testClasses = layout.buildDirectory.dir("chunk-generation-status/classes")

        val compileRoundtrip = tasks.register<JavaCompile>("compileChunkGenerationStatus") {
            source(testSource)
            classpath = main.compileClasspath + files(main.output)
            destinationDirectory.set(testClasses)
            options.release.set(21)
            dependsOn(tasks.named("classes"))
        }

        tasks.register<JavaExec>("chunkGenerationStatus") {
            dependsOn(compileRoundtrip)
            classpath = main.runtimeClasspath + files(testClasses)
            mainClass.set("net.rasanovum.cartography.map.ChunkGenerationStatusTest")
            providers.gradleProperty("worldBenchmarkDir").orNull?.let { args(it) }
            providers.gradleProperty("diskRefreshDir").orNull?.let { systemProperty("diskRefreshDir", it) }
            workingDir(layout.buildDirectory.dir("chunk-generation-status").get().asFile)
        }
    }
}

