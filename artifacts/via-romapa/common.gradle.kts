apply(from = rootProject.file("gradle/library-common.gradle.kts"))
tasks.withType<Jar>().configureEach {
    from(rootProject.file("LICENSE.md")) { rename { "LICENSE-via-romapa" } }
}
