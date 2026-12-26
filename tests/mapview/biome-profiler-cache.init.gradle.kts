// Run with JDK 21: gradlew :1.21.1-fabric:biomeProfilerCache --init-script tests/mapview/biome-profiler-cache.init.gradle.kts
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.compile.JavaCompile

allprojects {
    if (name != "1.21.1-fabric") {
        return@allprojects
    }

    pluginManager.withPlugin("java") {
        val sourceSets = extensions.getByType<SourceSetContainer>()
        val main = sourceSets.getByName("main")
        val testSources = listOf("BiomePaletteTest", "BiomeProfilerTerrainTest")
            .map { rootProject.file("tests/mapview/$it.java") }
        val testClasses = layout.buildDirectory.dir("biome-profiler-cache/classes")

        val compileRoundtrip = tasks.register<JavaCompile>("compileBiomeProfilerCache") {
            source(testSources)
            classpath = main.compileClasspath + files(main.output)
            destinationDirectory.set(testClasses)
            options.release.set(21)
            dependsOn(tasks.named("classes"))
        }

        val terrain = tasks.register<JavaExec>("biomeProfilerTerrain") {
            dependsOn(compileRoundtrip)
            classpath = main.runtimeClasspath + files(testClasses)
            mainClass.set("net.rasanovum.cartography.map.BiomeProfilerTerrainTest")
            enableAssertions = true
            providers.gradleProperty("biomeProfilerSmokePalette").orNull?.let { args(rootProject.file(it).absolutePath) }
        }

        tasks.register<JavaExec>("biomeProfilerCache") {
            dependsOn(terrain)
            dependsOn(compileRoundtrip)
            classpath = main.runtimeClasspath + files(testClasses)
            mainClass.set("BiomePaletteTest")
            enableAssertions = true
            doFirst { workingDir.mkdirs() }
            workingDir(layout.buildDirectory.dir("biome-profiler-cache").get().asFile)
        }
    }
}
