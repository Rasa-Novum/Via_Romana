import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.compile.JavaCompile

allprojects {
    if (path != ":1.21.1-fabric") return@allprojects
    pluginManager.withPlugin("java") {
        val main = extensions.getByType<SourceSetContainer>().getByName("main")
        for (variant in listOf("current", "baseline")) {
            val output = layout.buildDirectory.dir("graph-benchmark/$variant")
            val compile = tasks.register<JavaCompile>("compileGraphBenchmark_${variant}") {
                if (variant == "baseline") {
                    source(rootProject.file("build/network-baseline/src"))
                    doFirst {
                        require(rootProject.file("build/network-baseline/src/net/rasanovum/viaromana/path/GraphMutationResult.java").isFile) {
                            "Run python tests/path/prepare_graph_baseline.py <pre-extraction-ref> first"
                        }
                    }
                } else {
                    source(rootProject.file("tests/path/GraphBenchmark.java"))
                }
                classpath = main.compileClasspath + files(main.output)
                destinationDirectory.set(output)
                options.release.set(21)
                dependsOn(tasks.named("classes"))
            }
            tasks.register<JavaExec>("graphBenchmark_${variant}") {
                dependsOn(compile)
                classpath = files(output) + main.runtimeClasspath
                mainClass.set("GraphBenchmark")
                workingDir(output.get().asFile)
                jvmArgs("-Xms512m", "-Xmx2g")
            }
        }
    }
}
