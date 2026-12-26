import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.rasanovum.viaromana.ViaRomanaPermissions;
import net.rasanovum.viaromana.api.group.Group;
import net.rasanovum.viaromana.api.group.Group.Governance;
import net.rasanovum.viaromana.api.group.GroupApi;
import net.rasanovum.viaromana.api.group.GroupApi.Action;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.group.GroupEvents;
import net.rasanovum.viaromana.api.group.GroupTerritory;
import net.rasanovum.viaromana.group.GroupPermissions;
import net.rasanovum.viaromana.group.GroupRegistry;
import net.rasanovum.viaromana.group.GroupStore;
import net.rasanovum.viaromana.network.packets.GroupMutationC2S;
import net.rasanovum.viaromana.network.packets.GroupSyncS2C;
import net.rasanovum.rosetta.network.RosettaNetwork;
import net.rasanovum.viaromana.path.DestinationMetadata;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.PathGraph;
import net.rasanovum.viaromana.path.PathNetwork;

public final class GroupSystemTest {
    public static void main(String[] args) {
        hierarchyAndInvariants();
        standaloneEditPreservesCapital();
        nbtRoundtripAndOutOfOrderParentLoading();
        chunkedSnapshotParentOrder();
        externalIndexMaintenance();
        emblemRoundtripAndExtensibility();
        inventoryEmblemOrder();
        groupColorResolutionAndApi();
        RoundedHullTest.run();
        territoryContainmentAndDeepestMatch();
        registrationAndSync();
        permissionsMatrixAndProviderOverride();
        ensureHierarchyAndReparentAutoPopulatesAncestry();
        System.out.println("GroupSystemTest passed");
    }

    private static void standaloneEditPreservesCapital() {
        ServerLevel level = new ServerLevel();
        ServerPlayer owner = new ServerPlayer(level, UUID.randomUUID());
        BlockPos capital = new BlockPos(10, 64, -20);
        UUID id = GroupApi.create(level, Group.draft("Roma").owner(owner.getUUID()).capital(capital)).id();
        GroupMutationC2S.update(id, "Rome", null, null, false, null).handle(level, owner);
        require(GroupApi.get(level, id).orElseThrow().name().equals("Rome"), "standalone edit rejected");
        GroupMutationC2S.update(id, "Roma Nova", null, null, false, capital).handle(level, owner);
        Group edited = GroupApi.get(level, id).orElseThrow();
        require(edited.name().equals("Roma Nova") && capital.equals(edited.capital()), "old client capital rejected");
        GroupMutationC2S.update(id, "Invalid", null, null, true, BlockPos.ZERO).handle(level, owner);
        require(edited.equals(GroupApi.get(level, id).orElseThrow()), "unverified capital accepted");
        GroupMutationC2S.update(id, "Cleared", null, null, true, null).handle(level, owner);
        require(GroupApi.get(level, id).orElseThrow().capital() == null, "explicit clear ignored");
    }

    private static void groupColorResolutionAndApi() {
        ServerLevel level = new ServerLevel();
        GroupEmblem banner = GroupEmblem.banner(DyeColor.RED, List.of());
        Group empty = group("Uncolored", null);
        require(empty.resolveColor() == Group.DEFAULT_COLOR, "default outline color");
        require(empty.color() == null, "default is not a custom override");
        require(Group.fromNbt(empty.toNbt()).color() == null, "legacy NBT without color");
        Group dyed = empty.with(d -> d.emblem(banner));
        require(dyed.resolveColor() == 0xB02E26, "banner base color");
        Group custom = dyed.with(d -> d.color(0xFF123456));
        require(custom.color() == 0x123456 && custom.resolveColor() == 0x123456, "custom RGB normalization");
        require(custom.equals(Group.fromNbt(custom.toNbt())), "custom color NBT roundtrip");
        require(custom.with(d -> d.color(null)).equals(dyed), "clearing override");
        require(custom.with(d -> d.name("Renamed").emblem(GroupEmblem.defaultEmblem())).color() == 0x123456,
                "other group edits must preserve custom color");

        GroupTerritory territory = new GroupTerritory(0xFF654321, List.of(new GroupTerritory.Polygon(List.of(
                new GroupTerritory.Point2D(0, 0), new GroupTerritory.Point2D(4, 0), new GroupTerritory.Point2D(0, 4)))));
        require(dyed.with(d -> d.territory(territory)).resolveColor() == 0x654321, "explicit territory color");
        require(custom.with(d -> d.territory(territory)).resolveColor() == 0x123456, "override applies to territory too");
        require(dyed.with(d -> d.territory(new GroupTerritory(0x654321, List.of()))).resolveColor() == 0xB02E26,
                "empty territory must not replace banner color");

        Group created = GroupApi.create(level, Group.draft("Color API").color(0x223344).emblem(banner));
        UUID id = created.id();
        require(GroupApi.get(level, id).map(Group::resolveColor).orElseThrow() == 0x223344, "create and query color");
        require(GroupApi.get(level, id).map(Group::color).orElseThrow() == 0x223344, "query explicit override");
        GroupApi.upsert(level, Group.draft("Updated").id(id).color(0x445566));
        require(GroupApi.get(level, id).map(Group::resolveColor).orElseThrow() == 0x445566, "upsert color");
        GroupApi.upsert(level, Group.draft("Renamed").id(id));
        require(GroupApi.get(level, id).map(Group::resolveColor).orElseThrow() == 0x445566, "unspecified upsert preserves override");
        GroupApi.update(level, id, d -> d.color(0));
        require(GroupApi.get(level, id).map(Group::resolveColor).orElseThrow() == 0, "black is a valid override");
        GroupApi.upsert(level, Group.draft("Cleared").id(id).color(null));
        require(GroupApi.get(level, id).map(Group::resolveColor).orElseThrow() == 0xB02E26, "explicit null in upsert clears override");
        require(GroupApi.get(level, id).map(Group::color).isEmpty(), "cleared override absent");
        UUID missing = UUID.randomUUID();
        require(GroupApi.get(level, missing).isEmpty() && GroupApi.update(level, missing, d -> d.color(1)).isEmpty(),
                "missing group color operations");
    }

    private static void hierarchyAndInvariants() {
        GroupRegistry reg = new GroupRegistry();
        Group continent = group("Europa", null);
        Group country = group("Roman Empire", continent.id());
        Group province = group("Latium", country.id());
        Group city = group("Ostia", province.id());
        reg.put(continent);
        reg.put(country);
        reg.put(province);
        reg.put(city);

        require(reg.depth(city.id()) == 4, "depth mismatch");
        require(reg.lineage(city.id()).stream().map(Group::name).toList()
                .equals(List.of("Europa", "Roman Empire", "Latium", "Ostia")), "lineage mismatch");
        require(reg.ancestors(city.id()).stream().map(Group::name).toList()
                .equals(List.of("Latium", "Roman Empire", "Europa")), "ancestors mismatch");
        require(reg.isDescendantOf(city.id(), continent.id()), "expected descendant check to pass");
        require(!reg.isDescendantOf(continent.id(), continent.id()), "self is not strict descendant");
        require(!reg.canReparent(continent.id(), city.id()), "cycle reparent must be rejected");

        boolean threw = false;
        try {
            reg.put(continent.with(d -> d.parent(city.id())));
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        require(threw, "cyclic put must throw");

        // Depth cap enforcement (MAX_DEPTH = 8)
        UUID prev = city.id();
        for (int i = 5; i <= GroupRegistry.MAX_DEPTH; i++) {
            Group g = group("Tier_" + i, prev);
            reg.put(g);
            prev = g.id();
        }
        threw = false;
        try {
            reg.put(group("TooDeep", prev));
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        require(threw, "exceeding MAX_DEPTH must throw");

        // Dissolve reparents direct children to parent
        reg.dissolve(province.id());
        require(reg.get(province.id()).isEmpty(), "dissolved group still present");
        require(reg.get(city.id()).orElseThrow().parentId().equals(country.id()),
                "dissolve did not reparent child to grandparent");
    }

    private static void nbtRoundtripAndOutOfOrderParentLoading() {
        GroupRegistry source = new GroupRegistry();
        Group parent = group("Italia", null);
        Group child = group("Roma", parent.id()).with(d -> d.capital(new BlockPos(10, 64, -20)));
        source.put(parent);
        source.put(child);

        CompoundTag saved = source.toNbt();
        // Reverse order in NBT so child appears before parent
        ListTag list = (ListTag) saved.raw("groups");
        ListTag reversed = new ListTag();
        reversed.add(list.get(1));
        reversed.add(list.get(0));
        CompoundTag reordered = new CompoundTag();
        reordered.put("groups", reversed);

        GroupRegistry loaded = new GroupRegistry();
        loaded.loadNbt(reordered);
        require(loaded.all().size() == 2, "expected both groups loaded");
        Group restoredChild = loaded.get(child.id()).orElseThrow();
        require(parent.id().equals(restoredChild.parentId()), "out-of-order parent link lost");
        require(new BlockPos(10, 64, -20).equals(restoredChild.capital()), "capital lost");
    }

    private static void chunkedSnapshotParentOrder() {
        ServerLevel level = new ServerLevel();
        GroupRegistry registry = GroupStore.server(level);
        Group child = group("Early child", null);
        registry.put(child);
        for (int i = 0; i < 255; i++) registry.put(group("Filler " + i, null));
        Group parent = group("Late parent", null);
        registry.put(parent);
        registry.put(child.with(d -> d.parent(parent.id())));

        RosettaNetwork.SENT.clear();
        GroupStore.syncToPlayer(new ServerPlayer(level, UUID.randomUUID()));
        require(RosettaNetwork.SENT.size() == 2, "expected snapshot across two chunks");
        for (Object packet : RosettaNetwork.SENT) {
            GroupSyncS2C sync = (GroupSyncS2C) packet;
            GroupStore.applyClientSync(sync.dimension(), sync.mode(), sync.deletedId(), sync.groups());
        }
        require(GroupStore.client().all().size() == 257, "chunked snapshot lost groups");
        require(GroupStore.client().get(child.id()).orElseThrow().parentId().equals(parent.id()),
                "child received before its late-inserted parent");

        level.online.add(new ServerPlayer(level, UUID.randomUUID()));
        RosettaNetwork.SENT.clear();
        GroupStore.markDirtyAndSyncDelete(level, UUID.randomUUID(), registry.all());
        require(RosettaNetwork.SENT.size() == 2, "large delete was not paged");
        GroupSyncS2C first = (GroupSyncS2C) RosettaNetwork.SENT.get(0);
        GroupSyncS2C second = (GroupSyncS2C) RosettaNetwork.SENT.get(1);
        require(first.mode() == GroupSyncS2C.Mode.DELETE && first.deletedId() != null, "missing first delete");
        require(second.mode() == GroupSyncS2C.Mode.UPSERT && second.deletedId() == null, "repeated delete");
        require(first.groups().size() + second.groups().size() == 257, "reparent updates lost");
    }

    private static void externalIndexMaintenance() {
        GroupRegistry registry = new GroupRegistry();
        var firstRef = new Group.ExternalRef(ResourceLocation.parse("test:group"), "one");
        var secondRef = new Group.ExternalRef(ResourceLocation.parse("test:group"), "two");
        Group parent = group("Parent", null).with(d -> d.external(firstRef));
        Group child = group("Child", parent.id()).with(d -> d.external(secondRef));
        registry.replaceAll(List.of(child, parent));
        require(registry.roots().equals(List.of(parent)), "bulk root index");
        require(registry.children(parent.id()).equals(List.of(child)), "bulk child index");
        require(registry.byExternal(secondRef).orElseThrow().equals(child), "bulk external index");
        registry.put(parent.with(d -> d.external(null)));
        require(registry.byExternal(firstRef).isEmpty(), "stale external index after edit");
        registry.dissolve(parent.id());
        require(registry.roots().equals(List.of(child.with(d -> d.parent(null)))), "promoted child missing from roots");
        require(registry.children(parent.id()).isEmpty(), "stale children after dissolve");
        require(registry.byExternal(secondRef).orElseThrow().parentId() == null, "stale external index after promotion");
    }

    private static void emblemRoundtripAndExtensibility() {
        GroupEmblem def = GroupEmblem.defaultEmblem();
        require(def.equals(GroupEmblem.fromNbt(def.toNbt())), "default emblem roundtrip failed");

        GroupEmblem icon = GroupEmblem.icon(ResourceLocation.parse("via_romana:group_emblems/rome.png"));
        GroupEmblem iconCopy = GroupEmblem.fromNbt(icon.toNbt());
        require(icon.equals(iconCopy) && iconCopy.iconKey().orElseThrow().toString().equals("via_romana:group_emblems/rome.png"),
                "icon emblem roundtrip failed");

        GroupEmblem banner = GroupEmblem.banner(
                DyeColor.RED,
                List.of(
                        new GroupEmblem.BannerLayer(ResourceLocation.parse("minecraft:stripe_middle"), DyeColor.YELLOW),
                        new GroupEmblem.BannerLayer(ResourceLocation.parse("minecraft:border"), DyeColor.BLACK)));
        GroupEmblem bannerCopy = GroupEmblem.fromNbt(banner.toNbt());
        require(banner.equals(bannerCopy), "banner emblem roundtrip failed");
        require(bannerCopy.bannerData().orElseThrow().baseColor() == DyeColor.RED, "banner base color mismatch");
        require(bannerCopy.bannerData().orElseThrow().layers().size() == 2, "banner layers count mismatch");

        // Unknown external emblem payload (e.g. Joy of Painting) must roundtrip losslessly
        CompoundTag customTag = new CompoundTag();
        customTag.putString("canvasId", "painting_42");
        GroupEmblem custom = new GroupEmblem(ResourceLocation.parse("xercapaint:painting"), customTag);
        GroupEmblem customRestored = GroupEmblem.fromNbt(custom.toNbt());
        require(custom.equals(customRestored), "unknown addon emblem payload mutated on roundtrip");
        // Verify immutability of defensive copy
        customTag.putString("canvasId", "mutated");
        require(!custom.equals(new GroupEmblem(custom.type(), customTag)), "emblem tag was not defensively copied");
    }

    private static void inventoryEmblemOrder() {
        Player player = new Player(UUID.randomUUID());
        ItemStack held = new ItemStack();
        ItemStack offhand = new ItemStack();
        ItemStack duplicate = new ItemStack();
        ItemStack hotbar = new ItemStack();
        ItemStack backpack = new ItemStack();
        GroupEmblem red = GroupEmblem.banner(DyeColor.RED, List.of());
        GroupEmblem blue = GroupEmblem.banner(DyeColor.BLUE, List.of());
        GroupEmblem green = GroupEmblem.banner(DyeColor.GREEN, List.of());
        GroupEmblem pattern = GroupEmblem.banner(DyeColor.RED, List.of(
                new GroupEmblem.BannerLayer(ResourceLocation.parse("minecraft:border"), DyeColor.BLACK)));
        var emblems = java.util.Map.of(held, red, duplicate, red, offhand, blue, hotbar, green, backpack, pattern);
        GroupEmblem.registerItemExtractor(ResourceLocation.parse("test:inventory_emblem"), 0,
                stack -> java.util.Optional.ofNullable(emblems.get(stack)));

        player.getInventory().setItem(0, held);
        player.getInventory().setItem(40, offhand);
        player.getInventory().setItem(1, duplicate);
        player.getInventory().setItem(8, hotbar);
        player.getInventory().setItem(35, backpack);
        require(GroupEmblem.extractFromPlayer(player).stream().map(GroupEmblem.ExtractedEmblem::emblem).toList()
                .equals(List.of(red, blue, green, pattern)), "hand/inventory order or distinct banner data changed");
        ResourceLocation customIconKey = ResourceLocation.parse("via_romana:house");
        List<GroupEmblem> catalog = GroupEmblem.catalog(player, List.of(customIconKey), pattern);
        require(catalog.equals(List.of(
                GroupEmblem.defaultEmblem(), red, blue, green, pattern, GroupEmblem.icon(customIconKey))),
                "group catalog did not show distinct inventory emblems after default icon");
        player.getInventory().setItem(35, ItemStack.EMPTY);
        require(GroupEmblem.extractFromPlayer(player).stream().map(GroupEmblem.ExtractedEmblem::emblem).toList()
                .equals(List.of(red, blue, green)), "removed inventory emblem remained available");
        List<GroupEmblem> withoutBanner = GroupEmblem.catalog(player, List.of(customIconKey), pattern);
        require(withoutBanner.equals(List.of(
                GroupEmblem.defaultEmblem(), red, blue, green, GroupEmblem.icon(customIconKey), pattern)),
                "saved banner was lost when player removed it from inventory");
    }

    private static void territoryContainmentAndDeepestMatch() {
        GroupTerritory countryBox = new GroupTerritory(
                0xFFAA2211,
                List.of(new GroupTerritory.Polygon(List.of(
                        new GroupTerritory.Point2D(-100, -100),
                        new GroupTerritory.Point2D(100, -100),
                        new GroupTerritory.Point2D(100, 100),
                        new GroupTerritory.Point2D(-100, 100)))));
        GroupTerritory cityBox = new GroupTerritory(
                0xFF2255AA,
                List.of(new GroupTerritory.Polygon(List.of(
                        new GroupTerritory.Point2D(0, 0),
                        new GroupTerritory.Point2D(40, 0),
                        new GroupTerritory.Point2D(40, 40),
                        new GroupTerritory.Point2D(0, 40)))));

        GroupTerritory restored = GroupTerritory.fromNbt(cityBox.toNbt());
        require(cityBox.equals(restored), "territory NBT roundtrip failed");

        GroupRegistry reg = new GroupRegistry();
        Group country = group("Country", null).with(d -> d.territory(countryBox));
        Group city = group("City", country.id()).with(d -> d.territory(cityBox));
        reg.put(country);
        reg.put(city);

        require(reg.findContaining(20, 20).orElseThrow().id().equals(city.id()),
                "deepest nested territory should match first");
        require(reg.findContaining(-50, -50).orElseThrow().id().equals(country.id()),
                "outer territory should match outside city");
        require(reg.findContaining(200, 200).isEmpty(), "outside all territories should be empty");
    }

    private static void registrationAndSync() {
        ViaRomanaPermissions.register();
        var nodes = net.rasanovum.rosetta.permission.Permissions.NODES;
        var expected = Map.ofEntries(
                Map.entry("via_romana.charting", 0), Map.entry("via_romana.path.edit", 0),
                Map.entry("via_romana.path.edit_any", 0), Map.entry("via_romana.link", 0),
                Map.entry("via_romana.teleport", 0), Map.entry("via_romana.group.create_root", 0),
                Map.entry("via_romana.group.admin", 2), Map.entry("via_romana.command.paths", 2),
                Map.entry("via_romana.command.map", 2), Map.entry("via_romana.command.config", 2));
        var expectedSynced = java.util.Set.of(
                "via_romana.charting", "via_romana.path.edit", "via_romana.path.edit_any",
                "via_romana.link", "via_romana.teleport", "via_romana.group.create_root", "via_romana.group.admin");
        require(nodes.keySet().equals(expected.keySet()), "all nodes must register eagerly");
        expected.forEach((id, required) -> {
            var node = nodes.get(id);
            require(node.defaultLevel() == required, id + " default mismatch");
            require(node.isSynced() == expectedSynced.contains(id), id + " synced flag mismatch");
        });

        var server = new net.minecraft.server.MinecraftServer();
        var player = new ServerPlayer(new ServerLevel(), UUID.randomUUID());
        server.players.players.add(player);
        ViaRomanaPermissions.CHARTING.override(player, false);
        ViaRomanaPermissions.LINK.override(player, false);
        ViaRomanaPermissions.PATH_EDIT_ANY.override(player, false);
        ViaRomanaPermissions.GROUP_ADMIN.override(player, true);
        var synced = net.rasanovum.rosetta.permission.Permissions.SYNCED_PACKETS;
        synced.clear();
        ViaRomanaPermissions.syncAll(server);
        require(synced.equals(List.of(Map.of(
                        "via_romana.charting", false,
                        "via_romana.path.edit", true,
                        "via_romana.path.edit_any", false,
                        "via_romana.link", false,
                        "via_romana.teleport", true,
                        "via_romana.group.create_root", true,
                        "via_romana.group.admin", true))),
                "sync must send resolved gameplay nodes via Rosetta Permissions");
        synced.clear();
    }

    private static void permissionsMatrixAndProviderOverride() {
        ServerLevel level = new ServerLevel();
        UUID ownerId = UUID.randomUUID();
        UUID outsiderId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        ServerPlayer owner = new ServerPlayer(level, ownerId);
        ServerPlayer outsider = new ServerPlayer(level, outsiderId);
        ServerPlayer op = new ServerPlayer(level, adminId);
        op.permissionLevel = 2;

        GroupRegistry reg = new GroupRegistry();
        Group country = new Group(
                UUID.randomUUID(),
                null,
                "Roman Empire",
                GroupEmblem.defaultEmblem(),
                ownerId,
                Governance.PROTECTED,
                null,
                null,
                null,
                null);
        Group province = new Group(
                UUID.randomUUID(),
                country.id(),
                "Latium",
                GroupEmblem.defaultEmblem(),
                outsiderId,
                Governance.CLOSED,
                null,
                null,
                null,
                null);
        Group openTown = new Group(
                UUID.randomUUID(),
                null,
                "Freeville",
                GroupEmblem.defaultEmblem(),
                ownerId,
                Governance.OPEN,
                null,
                null,
                null,
                null);
        reg.put(country);
        reg.put(province);
        reg.put(openTown);

        // Outsider can attach and create child under PROTECTED country, but CANNOT edit or dissolve country
        require(GroupPermissions.check(level, outsider, reg, Action.ATTACH_DESTINATION, country, null).allowed(),
                "outsider should join PROTECTED group");
        require(GroupPermissions.check(level, outsider, reg, Action.CREATE_CHILD, null, country).allowed(),
                "outsider should create city under PROTECTED country");
        require(!GroupPermissions.check(level, outsider, reg, Action.EDIT, country, null).allowed(),
                "outsider must not edit PROTECTED country");
        require(!GroupPermissions.check(level, outsider, reg, Action.DISSOLVE, country, null).allowed(),
                "outsider must not dissolve PROTECTED country");

        // Country owner governs descendant CLOSED province via downward inheritance
        require(GroupPermissions.check(level, owner, reg, Action.EDIT, province, null).allowed(),
                "ancestor owner should govern descendant group");
        require(!GroupPermissions.check(level, outsider, reg, Action.MOVE, province, openTown).allowed(),
                "outsider cannot detach child from PROTECTED country");

        // CLOSED blocks non-stewards from joining or adding children
        ServerPlayer thirdPlayer = new ServerPlayer(level, UUID.randomUUID());
        require(!GroupPermissions.check(level, thirdPlayer, reg, Action.ATTACH_DESTINATION, province, null).allowed(),
                "third player must not join CLOSED group");
        require(GroupPermissions.check(level, op, reg, Action.EDIT, country, null).allowed(),
                "OP must bypass seal");

        ViaRomanaPermissions.GROUP_CREATE_ROOT.override(outsider, false);
        require(!GroupPermissions.canCreateRootLevel(outsider), "root node denial must block root creation");
        ViaRomanaPermissions.GROUP_CREATE_ROOT.override(outsider, true);
        ViaRomanaPermissions.PATH_EDIT.override(outsider, false);
        require(!GroupPermissions.canCreateRootLevel(outsider), "path edit denial must also block root creation");
        require(!GroupPermissions.canUseOpen(outsider), "path edit denial must block OPEN use");
        ViaRomanaPermissions.PATH_EDIT.override(outsider, true);
        require(GroupPermissions.canCreateRootLevel(outsider), "both nodes allow root creation");

        ViaRomanaPermissions.GROUP_ADMIN.override(outsider, true);
        require(GroupPermissions.check(level, outsider, reg, Action.EDIT, province, null).allowed(),
                "non-op admin grant must bypass seal");
        ViaRomanaPermissions.GROUP_ADMIN.override(op, false);
        require(!GroupPermissions.check(level, op, reg, Action.EDIT, country, null).allowed(),
                "operator admin denial must respect seal");

        var client = new net.minecraft.world.entity.player.Player(UUID.randomUUID());
        require(GroupPermissions.canCreateRootLevel(client) && !GroupPermissions.isOperator(client),
                "pre-sync client fallback should use node defaults");
        net.rasanovum.rosetta.permission.Permissions.applyClientSync(Map.of(
                ViaRomanaPermissions.CHARTING.id(), false,
                ViaRomanaPermissions.PATH_EDIT.id(), true,
                ViaRomanaPermissions.PATH_EDIT_ANY.id(), false,
                ViaRomanaPermissions.LINK.id(), true,
                ViaRomanaPermissions.TELEPORT.id(), false,
                ViaRomanaPermissions.GROUP_CREATE_ROOT.id(), false,
                ViaRomanaPermissions.GROUP_ADMIN.id(), true,
                ViaRomanaPermissions.PATHS_COMMAND.id(), true));
        require(!GroupPermissions.canCreateRootLevel(client) && GroupPermissions.isOperator(client),
                "client group permissions must use server capabilities");
        require(ViaRomanaPermissions.has(client, ViaRomanaPermissions.LINK)
                        && !ViaRomanaPermissions.has(client, ViaRomanaPermissions.TELEPORT),
                "client link and teleport permissions must use independent synced nodes");
        require(!ViaRomanaPermissions.has(client, ViaRomanaPermissions.PATHS_COMMAND),
                "unsynced command nodes must use default levels");
        require(GroupPermissions.canCreateRootLevel(outsider)
                        && ViaRomanaPermissions.has(outsider, ViaRomanaPermissions.TELEPORT),
                "server must ignore client cache");
        net.rasanovum.rosetta.permission.Permissions.applyClientSync(null);
        require(GroupPermissions.canCreateRootLevel(client) && !GroupPermissions.isOperator(client),
                "disconnect must restore fallback");
        require(ViaRomanaPermissions.has(client, ViaRomanaPermissions.TELEPORT),
                "disconnect must restore teleport default");

        // External PermissionProvider override
        UUID blockedId = UUID.randomUUID();
        ServerPlayer special = new ServerPlayer(level, blockedId);
        GroupApi.registerPermissionProvider(new GroupApi.PermissionProvider() {
            @Override
            public ResourceLocation id() {
                return ResourceLocation.parse("test:faction_lock");
            }

            @Override
            public GroupApi.PermissionDecision check(
                    ServerLevel l, ServerPlayer p, Action a, Group t, Group np) {
                if (p.getUUID().equals(blockedId)) {
                    return GroupApi.PermissionDecision.deny(Component.literal("Denied by faction"));
                }
                return GroupApi.PermissionDecision.pass();
            }
        });
        require(!GroupPermissions.check(level, special, reg, Action.ATTACH_DESTINATION, openTown, null).allowed(),
                "PermissionProvider DENY must override OPEN seal");
    }

    private static void ensureHierarchyAndReparentAutoPopulatesAncestry() {
        ServerLevel level = new ServerLevel();
        List<GroupEvents.Change> recorded = new ArrayList<>();
        GroupEvents.register(recorded::add);

        ResourceLocation mod = ResourceLocation.parse("factions:test");
        List<Group> firstPass = GroupApi.ensureHierarchy(
                level,
                List.of(
                        Group.draft("Europa").external(mod, "continent:europa").governance(Governance.CLOSED),
                        Group.draft("Roman Empire").external(mod, "nation:rome").governance(Governance.PROTECTED),
                        Group.draft("Ostia").external(mod, "city:ostia")),
                null);
        require(firstPass.size() == 3, "expected 3 tiers created");
        Group europa = firstPass.get(0);
        Group rome = firstPass.get(1);
        Group ostia = firstPass.get(2);
        require(ostia.parentId().equals(rome.id()) && rome.parentId().equals(europa.id()),
                "hierarchy parents linked incorrectly");
        require(recorded.size() == 3, "expected 3 CREATED events");

        // Idempotent second call must produce identical IDs and zero new groups
        List<Group> secondPass = GroupApi.ensureHierarchy(
                level,
                List.of(
                        Group.draft("Europa").external(mod, "continent:europa"),
                        Group.draft("Roman Empire").external(mod, "nation:rome"),
                        Group.draft("Ostia").external(mod, "city:ostia")),
                null);
        require(secondPass.get(2).id().equals(ostia.id()), "ensureHierarchy was not idempotent");
        require(GroupApi.all(level).size() == 3, "duplicate groups created on second ensureHierarchy");
        require(recorded.size() == 3, "no-op hierarchy emitted events");
        require(secondPass.get(0).governance() == Governance.CLOSED, "upsert changed unspecified governance");

        // Attach a node to Ostia -> automatically populates ancestor lineage
        PathGraph graph = PathNetwork.TYPE.server(level);
        BlockPos posA = new BlockPos(100, 64, 100);
        BlockPos posB = new BlockPos(104, 64, 100);
        graph.connectPath(List.of(new Node(posA.asLong()), new Node(posB.asLong())), ignored -> java.util.Map.of());
        graph.setDestination(
                posA.asLong(),
                new DestinationMetadata(
                        posA.asLong(),
                        null,
                        new DestinationSettings("dest", "Harbor", "icon", null, null)));
        require(GroupApi.assignDestination(level, posA.asLong(), ostia.id()), "assignDestination failed");

        require(GroupApi.isMemberOf(level, posA.asLong(), europa.id()),
                "node in city must automatically count as member of root continent");
        require(GroupApi.destinationsIn(level, europa.id(), true).size() == 1,
                "destinationsIn(continent, true) must include city node");

        // Diplomacy switch: reparent Ostia under Carthage -> node lineage updates automatically
        Group carthage = GroupApi.create(level, Group.draft("Carthage").external(mod, "nation:carthage"));
        int beforeMove = recorded.size();
        GroupApi.upsert(level, Group.draft("Ostia renamed").id(ostia.id()).parent(carthage.id()));
        require(recorded.size() == beforeMove + 2, "combined upsert should emit two events");
        require(recorded.get(beforeMove).action() == GroupEvents.Action.REPARENTED
                && recorded.get(beforeMove + 1).action() == GroupEvents.Action.UPDATED, "upsert event order");
        require(GroupApi.reparent(level, carthage.id(), ostia.id()).isEmpty(), "invalid reparent accepted");
        require(recorded.size() == beforeMove + 2, "invalid reparent emitted events");
        GroupApi.reparent(level, ostia.id(), rome.id()).orElseThrow();
        GroupApi.reparent(level, ostia.id(), carthage.id()).orElseThrow();
        require(recorded.size() == beforeMove + 4
                && recorded.get(beforeMove + 2).action() == GroupEvents.Action.REPARENTED
                && recorded.get(beforeMove + 3).action() == GroupEvents.Action.REPARENTED,
                "standalone reparent event count");
        require(!GroupApi.isMemberOf(level, posA.asLong(), europa.id()),
                "after reparenting city, node should no longer be under old continent");
        require(GroupApi.isMemberOf(level, posA.asLong(), carthage.id()),
                "after reparenting city, node must immediately belong to new parent");

        // Dissolve Carthage -> Ostia promotes to root, node remains assigned to Ostia
        require(GroupApi.dissolve(level, carthage.id()), "dissolve failed");
        require(GroupApi.get(level, ostia.id()).orElseThrow().parentId() == null,
                "dissolved parent's child must promote to root");
        require(GroupApi.groupOf(level, posA.asLong()).orElseThrow().id().equals(ostia.id()),
                "node must retain Ostia membership");
    }

    private static Group group(String name, UUID parentId) {
        return new Group(
                UUID.randomUUID(),
                parentId,
                name,
                GroupEmblem.defaultEmblem(),
                null,
                Governance.OPEN,
                null,
                null,
                null,
                null);
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
