import org.gradle.api.tasks.SourceSetContainer

apply(from = rootProject.file("gradle/library-common.gradle.kts"))
configure<SourceSetContainer> {
    named("main") { java.srcDir(rootProject.file("artifacts/nexus/core/src/main/java")) }
}
