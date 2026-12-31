plugins { id("net.rasanovum.rosetta.library") }

rosetta {
    when (module) {
        "cartography" -> {
            modules("core", "networking", api = true)
            forgeMixins()
            val legacy = forge || (loader == "neoforge" && minecraft == "1.21.1")
            shaders("artifacts/cartography/shaders.json", if (legacy) module else null)
            runtimeLibrary(required("deps.mvstore"))
            sourceSets.test { compileClasspath += sourceSets.main.get().compileClasspath }
            tasks.test {
                enabled = false
                dependsOn("compileTestJava")
            }
        }
        "nexus" -> {
            modules("core", "networking", "attachments")
            sourceSets.main { java.srcDir(rootProject.file("artifacts/nexus/core/src/main/java")) }
        }
        else -> error("Unknown library $module")
    }
    if (module == "cartography") tasks.withType<Jar>().configureEach {
        from(rootProject.file("LICENSE.md")) { rename { "LICENSE-$module" } }
    }
}
