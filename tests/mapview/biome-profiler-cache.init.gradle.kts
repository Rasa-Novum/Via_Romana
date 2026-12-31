// gradlew :1.21.1-fabric:biomeProfilerCache :26.4-fabric:biomeProfilerTerrain -I tests/mapview/biome-profiler-cache.init.gradle.kts
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.compile.JavaCompile

allprojects {
    val materialRules = path == ":26.4-fabric"
    if (!materialRules && path != ":1.21.1-fabric") {
        return@allprojects
    }

    pluginManager.withPlugin("java") {
        val sourceSets = extensions.getByType<SourceSetContainer>()
        val main = sourceSets.getByName("main")
        val terrainTest = if (materialRules) "BiomeMaterialTest" else "BiomeProfilerTerrainTest"
        val testSources = if (materialRules) listOf(terrainTest) else listOf("BiomePaletteTest", terrainTest)
        val testClasses = layout.buildDirectory.dir("biome-profiler-cache/classes")

        val compileRoundtrip = tasks.register<JavaCompile>("compileBiomeProfilerCache") {
            source(testSources.map { rootProject.file("tests/mapview/$it.java") })
            classpath = main.compileClasspath + files(main.output)
            destinationDirectory.set(testClasses)
            options.release.set(if (materialRules) 25 else 21)
            dependsOn(tasks.named("classes"))
        }

        val terrain = tasks.register<JavaExec>("biomeProfilerTerrain") {
            dependsOn(compileRoundtrip)
            classpath = main.runtimeClasspath + files(testClasses)
            mainClass.set("net.rasanovum.cartography.map.$terrainTest")
            enableAssertions = true
            providers.gradleProperty("biomeProfilerSmokePalette").orNull?.let { args(rootProject.file(it).absolutePath) }
        }

        if (materialRules) return@withPlugin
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
