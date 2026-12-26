import java.lang.reflect.Method;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.MapColor;
import net.rasanovum.cartography.map.ServerMaps;
import net.rasanovum.cartography.mixins.ServerLevelMixin;
import net.rasanovum.viaromana.ViaRomanaConfig;
import net.rasanovum.viaromana.core.LinkHandler;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public final class MapBlockUpdateTest {
    public static void main(String[] args) throws Exception {
        Method change = ServerLevelMixin.class.getDeclaredMethod(
                "cartography$blockChanged", BlockPos.class, BlockState.class, BlockState.class, CallbackInfo.class);
        change.setAccessible(true);
        ServerLevel level = new ServerLevel();
        BlockPos surface = new BlockPos(-17, 64, -33);
        BlockState oldState = new BlockState(new MapColor(1), false);
        BlockState newState = new BlockState(new MapColor(2), false);
        change.invoke(level, surface, oldState, newState, null);
        assert level.cartography$peekMapManager() == null : "Uncharted block changes created terrain storage";
        assert ServerMaps.dirty == 0 : "Dormant map service queued work";
        level.cartography$getMapManager();
        change.invoke(level, surface, oldState, newState, null);
        assert ServerMaps.dirty == 1 : "Charted surface change did not queue a refresh";
        assert ServerMaps.last.equals(new ChunkPos(-2, -3)) : "Negative chunk coordinates changed";

        change.invoke(level, surface, oldState, oldState, null);
        change.invoke(level, new BlockPos(-17, 54, -33), oldState, newState, null);
        assert ServerMaps.dirty == 1 : "Identical or deep (>8 blocks below surface) change queued map work";
        change.invoke(level, surface, oldState, new BlockState(oldState.color(), false), null);
        change.invoke(level, new BlockPos(-17, 60, -33), oldState, newState, null);
        assert ServerMaps.dirty == 3 : "Same-color or within-8-block scan-depth change did not queue map work";
        level.cartography$getMapManager().charted = false;
        change.invoke(level, surface, oldState, newState, null);
        assert ServerMaps.dirty == 3 : "Uncharted terrain expanded map coverage";
        level.cartography$getMapManager().charted = true;
        level.source.chunk = null;
        change.invoke(level, surface, oldState, newState, null);
        assert ServerMaps.dirty == 3 : "Unloaded chunk queued work";

        ViaRomanaConfig.map_refresh_interval = 0;
        change.invoke(level, surface, new BlockState(oldState.color(), true), newState, null);
        assert ServerMaps.dirty == 3 : "Disabled refresh queued work";
        Method pathChange = net.rasanovum.viaromana.mixins.ServerLevelMixin.class.getDeclaredMethod(
                "viaromana_onBlockStateChange", BlockPos.class, BlockState.class, BlockState.class, CallbackInfo.class);
        pathChange.setAccessible(true);
        pathChange.invoke(level, surface, new BlockState(oldState.color(), true), newState, null);
        assert LinkHandler.destroyed == 1 : "Disabling map refresh suppressed sign destruction";
        ViaRomanaConfig.remove_node_on_invalid_path = true;
        var graph = net.rasanovum.viaromana.path.PathNetwork.graph;
        graph.nearby = java.util.List.of(
                new net.rasanovum.viaromana.path.Node(surface),
                new net.rasanovum.viaromana.path.Node(surface.offset(2, 2, 2)),
                new net.rasanovum.viaromana.path.Node(surface.offset(3, 0, 0)));
        pathChange.invoke(level, surface, newState, oldState, null);
        pathChange.invoke(level, surface, oldState, new BlockState(oldState.color(), true), null);
        assert graph.queries == 0 : "Changes that preserve infrastructure queried nodes";
        net.rasanovum.viaromana.util.PathUtils.quality = 0.3f;
        pathChange.invoke(level, surface, oldState, newState, null);
        assert graph.removed == 0 : "Infrastructure at threshold removed nodes";
        assert net.rasanovum.viaromana.util.PathUtils.checks == 2 : "Cube affected-node filtering failed";
        net.rasanovum.viaromana.util.PathUtils.quality = 0.2f;
        pathChange.invoke(level, surface, oldState, newState, null);
        assert graph.removed == 2 : "Did not remove all unsupported affected nodes";
        pathChange.invoke(level, surface, oldState, new BlockState(oldState.color(), true), null);
        assert graph.removed == 2 : "Path-to-path replacement removed nodes";
        level.loaded = false;
        pathChange.invoke(level, surface, oldState, newState, null);
        assert graph.removed == 2 : "Unloaded infrastructure removed nodes";

        ViaRomanaConfig.map_refresh_interval = 10;
        level.source.chunk = new LevelChunk();
        level.source.chunk.height = 100;
        level.minY = -32;
        level.dimension = new DimensionType(true, 96);
        change.invoke(level, new BlockPos(-17, 30, -33), oldState, newState, null);
        change.invoke(level, new BlockPos(-17, 63, -33), oldState, newState, null);
        assert ServerMaps.dirty == 5 : "Charted changes below the ceiling's logical top did not queue refreshes";
        change.invoke(level, new BlockPos(-17, 64, -33), oldState, newState, null);
        change.invoke(level, new BlockPos(-17, 65, -33), oldState, newState, null);
        level.cartography$getMapManager().charted = false;
        change.invoke(level, new BlockPos(-17, 30, -33), oldState, newState, null);
        assert ServerMaps.dirty == 5 : "Above-roof or uncharted cavern changes queued work";
        testBlockLight(change);
        System.out.println("MapBlockUpdateTest passed: charted color and cross-chunk light changes, cavern bounds and callback guards");
    }

    private static void testBlockLight(Method change) throws Exception {
        ServerLevel level = new ServerLevel();
        var manager = level.cartography$getMapManager();
        var air = new BlockState(MapColor.NONE, false);
        var torch = new BlockState(MapColor.NONE, false, 8);
        var origin = new ChunkPos(0, 0);
        var neighbor = new ChunkPos(1, 0);
        var border = new BlockPos(15, 61, 8);

        ServerMaps.marks.clear();
        change.invoke(level, border, air, torch, null);
        assert ServerMaps.marks.equals(List.of(origin, neighbor)) : "Same-color torch did not refresh across a border";

        manager.uncharted.add(origin);
        ServerMaps.marks.clear();
        change.invoke(level, border, torch, air, null);
        assert ServerMaps.marks.equals(List.of(neighbor)) : "Removing a torch in uncharted terrain must refresh the charted neighbor";

        ServerMaps.marks.clear();
        change.invoke(level, border.offset(0, -6, 0), air, torch, null);
        assert ServerMaps.marks.isEmpty() : "A deep torch queued map work";

        level.dimension = new DimensionType(true, 96);
        level.minY = -32;
        change.invoke(level, new BlockPos(15, 64, 8), air, torch, null);
        assert ServerMaps.marks.isEmpty() : "A torch at the ceiling's logical top queued map work";
        change.invoke(level, new BlockPos(15, 63, 8), air, torch, null);
        assert ServerMaps.marks.equals(List.of(neighbor)) : "A torch below the ceiling's logical top was ignored";

        manager.uncharted.clear();
        ServerMaps.marks.clear();
        change.invoke(level, border, air, new BlockState(new MapColor(3), false, 8), null);
        assert ServerMaps.marks.equals(List.of(origin, neighbor)) : "A combined color and emission change double-marked the chunk";
    }
}
