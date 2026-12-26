import dev.kikugie.stonecutter.build.StonecutterBuildExtension

val stonecutter = extensions.getByType<StonecutterBuildExtension>()
val fabric = project.name.endsWith("-fabric")
val compileConfiguration = if (fabric && stonecutter.eval(stonecutter.current.version, "<26.1")) "namedElements" else null
val mvstore = "com.h2database:h2-mvstore:2.3.232"

dependencies {
    add("compileOnly", project(path = ":via-romapa:${project.name}", configuration = compileConfiguration))
    for (library in listOf("nexus", "cartography")) {
        val path = ":$library:${project.name}"
        add("implementation", project(path = path, configuration = compileConfiguration))
        if (fabric) {
            add("include", project(path))
        } else {
            add("jarJar", project(path)) {
                capabilities { requireCapability("net.rasanovum.$library:$library-${project.name}") }
            }
        }
    }
    add(if (fabric) "include" else "jarJar", add("implementation", mvstore)!!)

    // Older ModDev runs require plain Java libraries on the legacy classpath.
    if (!fabric && stonecutter.eval(stonecutter.current.version, "<1.21.9")) {
        add("additionalRuntimeClasspath", mvstore)
    }
}
