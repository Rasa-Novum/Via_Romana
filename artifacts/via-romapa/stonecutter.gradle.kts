plugins {
    id("dev.kikugie.stonecutter")
    id("net.rasanovum.rosetta.stonecutter")
}
stonecutter.active("1.21.1-fabric")
rosettaStonecutter { profiles.set(setOf("common", "legacy1192Registries", "widgets", "rendering", "vanillaPackages", "guiMethods", "clientAnnotations")) }
