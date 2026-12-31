val candlelitRepository = rootProject.file(property("candlelit.maven.path") as String)
val runtimeTarget = findProperty("axon.runtime.minecraft")?.let { "$it-${property("deps.loader")}" } ?: project.name
val artifact = "candlelit-$runtimeTarget"
val version = property("deps.candlelit")
if (candlelitRepository.resolve("net/rasanovum/$artifact/$version/$artifact-$version.pom").isFile) {
    repositories {
        exclusiveContent {
            forRepository {
                maven {
                    name = "localCandlelit"
                    url = candlelitRepository.toURI()
                }
            }
            filter { includeModuleByRegex("net\\.rasanovum", "candlelit-.*") }
        }
    }

    val runtimeConfiguration = if (configurations.findByName("modRuntimeOnly") != null) "modRuntimeOnly" else "runtimeOnly"
    dependencies.add(runtimeConfiguration, "net.rasanovum:$artifact:$version")
}
