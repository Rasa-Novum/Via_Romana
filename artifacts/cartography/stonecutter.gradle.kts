plugins {
    id("dev.kikugie.stonecutter")
    id("net.rasanovum.rosetta.stonecutter")
}
stonecutter.active("1.21.1-fabric")
rosettaStonecutter { profiles.set(setOf("common", "legacy1192Registries", "rendering", "renderingMethods", "clientAnnotations")) }
stonecutter {
    parameters {
        val modern = eval(node.metadata.version, ">=26.1")
        replacements.string {
            direction = modern
            replace("onBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V",
                    "updatePOIOnBlockStateChange(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;)V")
        }
    }
}
