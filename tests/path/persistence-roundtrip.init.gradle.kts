// Run with JDK 21: gradlew :1.21.1-fabric:persistenceRoundtrip --init-script tests/path/persistence-roundtrip.init.gradle.kts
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
        val testSources = files(
            rootProject.file("tests/path/PersistenceRoundtripTest.java"),
            rootProject.file("tests/path/ReleaseSafetyTest.java"),
            rootProject.file("tests/path/AddonApiTest.java"),
            rootProject.file("tests/path/BufferCodecTest.java"),
            rootProject.file("tests/path/NetworkReadinessTest.java"),
            rootProject.file("tests/path/LegacyPathDataTest.java"),
            rootProject.file("tests/core/LegacyConfigMigrationTest.java")
        )
        val testClasses = layout.buildDirectory.dir("persistence-roundtrip/classes")

        val compileRoundtrip = tasks.register<JavaCompile>("compilePersistenceRoundtrip") {
            source(testSources)
            classpath = main.compileClasspath + files(main.output)
            destinationDirectory.set(testClasses)
            options.release.set(21)
            dependsOn(tasks.named("classes"))
        }

        tasks.register<JavaExec>("persistenceRoundtrip") {
            dependsOn(compileRoundtrip)
            classpath = main.runtimeClasspath + files(testClasses)
            mainClass.set("PersistenceRoundtripTest")
            workingDir(layout.buildDirectory.dir("persistence-roundtrip").get().asFile)
        }
    }
}
