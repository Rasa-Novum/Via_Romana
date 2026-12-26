val candlelitRepository = rootProject.file(property("candlelit.maven.path") as String)
if (candlelitRepository.isDirectory) {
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

    // Legacy Loom and LegacyForge expose modRuntimeOnly; modern Loom and ModDev use runtimeOnly.
    val runtimeConfiguration = if (configurations.findByName("modRuntimeOnly") != null) "modRuntimeOnly" else "runtimeOnly"
    dependencies.add(runtimeConfiguration, "net.rasanovum:candlelit-${project.name}:${property("deps.candlelit")}")
}
