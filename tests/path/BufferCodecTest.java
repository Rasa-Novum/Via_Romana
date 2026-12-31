import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BannerPattern;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.rasanovum.viaromana.group.BannerEmblemSupport;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.nexus.EditSession;
import net.rasanovum.nexus.minecraft.BufferCodec;
import net.rasanovum.nexus.minecraft.NetworkEdits;
import net.rasanovum.viaromana.charting.ChartingSample;
import net.rasanovum.viaromana.charting.ChartingService;
import net.rasanovum.viaromana.client.data.ChartingSession;
import net.rasanovum.viaromana.network.packets.SignLinkRequestC2S;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import net.rasanovum.viaromana.path.DestinationSettings;
import net.rasanovum.viaromana.path.LinkRequest;
import net.rasanovum.viaromana.path.Node;
import net.rasanovum.viaromana.path.NodeType;

/** Real Minecraft/Netty checks for shared codec composition and buffer ownership. */
public final class BufferCodecTest {
    private record Sample(int kind, int value) {}

    private static final BufferCodec<List<Sample>> SAMPLES = BufferCodec.palettedList(
            3,
            Sample::kind,
            new BufferCodec<>((buffer, kind) -> buffer.writeVarInt(kind), buffer -> buffer.readVarInt()),
            (buffer, sample) -> buffer.writeInt(sample.value()),
            (buffer, kind) -> new Sample(kind, buffer.readInt()));

    public static void run() throws ReflectiveOperationException {
        bufferOwnership();
        palettes();
        chartSamples();
        stagedLinks();
        groupSelection();
        bannerItemExtraction();
        System.out.println(
                "BufferCodecTest passed: buffer release, framing, palettes, malformed input, chart requests, and staged links");
    }

    private static void bufferOwnership() {
        AtomicReference<FriendlyByteBuf> owned = new AtomicReference<>();
        BufferCodec<Integer> integer = new BufferCodec<>(
                (buffer, value) -> {
                    owned.set(buffer);
                    buffer.writeInt(value);
                },
                buffer -> {
                    owned.set(buffer);
                    return buffer.readInt();
                });
        byte[] encoded = integer.encode(42);
        require(owned.get().refCnt() == 0, "encode leaked its buffer");
        require(integer.decode(encoded) == 42 && owned.get().refCnt() == 0, "decode leaked its buffer");
        rejects(() -> integer.decode(Arrays.copyOf(encoded, 3)));
        require(owned.get().refCnt() == 0, "truncated decode leaked its buffer");
        rejects(() -> integer.decode(Arrays.copyOf(encoded, 5)));
        require(owned.get().refCnt() == 0, "trailing data leaked its buffer");

        BufferCodec<Integer> failing = new BufferCodec<>(
                (buffer, value) -> {
                    owned.set(buffer);
                    throw new IllegalArgumentException("intentional writer failure");
                },
                buffer -> {
                    owned.set(buffer);
                    throw new IllegalArgumentException("intentional reader failure");
                });
        rejects(() -> failing.encode(42));
        require(owned.get().refCnt() == 0, "failed encode leaked its buffer");
        rejects(() -> failing.decode(encoded));
        require(owned.get().refCnt() == 0, "failed decode leaked its buffer");

        FriendlyByteBuf callerOwned = new FriendlyByteBuf(Unpooled.buffer());
        try {
            integer.write(callerOwned, 42);
            callerOwned.writeByte(7);
            require(
                    integer.read(callerOwned) == 42 && callerOwned.readByte() == 7,
                    "field codec consumed following data");
            require(callerOwned.refCnt() == 1, "field codec released caller's buffer");
        } finally {
            callerOwned.release();
        }

        UUID owner = UUID.fromString("12345678-1234-5678-9abc-def012345678");
        byte[] ownerBytes = BufferCodec.UUID.encode(owner);
        require(ownerBytes.length == 16 && BufferCodec.UUID.decode(ownerBytes).equals(owner), "UUID format changed");
        rejects(() -> BufferCodec.UUID.decode(Arrays.copyOf(ownerBytes, 15)));
        rejects(() -> BufferCodec.UUID.decode(Arrays.copyOf(ownerBytes, 17)));
    }

    private static void palettes() {
        List<Sample> values = List.of(new Sample(7, 10), new Sample(9, 20), new Sample(7, 30));
        byte[] encoded = SAMPLES.encode(values);
        require(encoded[0] == 3 && encoded[1] == 2, "repeated palette values were duplicated");
        require(SAMPLES.decode(encoded).equals(values), "palette list roundtrip changed values/order");
        require(SAMPLES.decode(SAMPLES.encode(List.of())).isEmpty(), "empty palette list failed");
        rejects(() -> SAMPLES.encode(List.of(values.get(0), values.get(0), values.get(0), values.get(0))));
        rejects(() -> SAMPLES.decode(new byte[]{ 4, 0, 0, 0, 0, 0 })); // Too many samples.
        rejects(() -> SAMPLES.decode(new byte[]{ 1, 2, 0, 0 })); // Palette larger than sample count.
        rejects(() -> SAMPLES.decode(new byte[]{ 1, 0, 0 })); // Referenced empty palette.
        byte[] invalidIndex = encoded.clone();
        invalidIndex[4] = 2;
        rejects(() -> SAMPLES.decode(invalidIndex));
        rejects(() -> SAMPLES.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        rejects(() -> SAMPLES.decode(new byte[]{ -1, -1, -1, -1, 15, 0 })); // Negative list count.
    }

    private static void chartSamples() {
        List<Node.NodeData> samples = List.of(
                new Node.NodeData(new BlockPos(-14, -28, 30), 0.625F, NodeType.TELEPORT),
                new Node.NodeData(new BlockPos(-13, -28, 30), 0.875F, NodeType.CHARTING_PREVIEW),
                new Node.NodeData(new BlockPos(-12, -28, 30), 1F, NodeType.TELEPORT));
        require(
                Node.NodeData.CODEC.decode(Node.NodeData.CODEC.encode(samples)).equals(samples),
                "chart sample fields changed");
        BufferCodec<List<Node.NodeData>> legacyCharting = BufferCodec.palettedList(
                Node.NodeData.MAX_NODES, Node.NodeData::type, NodeType.CODEC,
                (buffer, node) -> {
                    buffer.writeBlockPos(node.pos());
                    buffer.writeFloat(node.quality());
                    buffer.writeFloat(2.375F);
                },
                (buffer, type) -> {
                    BlockPos pos = buffer.readBlockPos();
                    float quality = buffer.readFloat();
                    require(buffer.readFloat() == 0.0F, "reserved charting float changed");
                    return new Node.NodeData(pos, quality, type);
                });
        require(Node.NodeData.CODEC.decode(legacyCharting.encode(samples)).equals(samples),
                "legacy charting payload changed sample data");
        require(legacyCharting.decode(Node.NodeData.CODEC.encode(samples)).equals(samples),
                "new charting payload changed legacy framing");
        List<Node> nodes = samples.stream().map(Node.NodeData::create).toList();
        BufferCodec<List<Node>> legacyNodes = BufferCodec.palettedList(
                4_000_000, Node::getType, NodeType.CODEC,
                (buffer, node) -> {
                    buffer.writeLong(node.getPos());
                    buffer.writeFloat(node.getQuality());
                    buffer.writeByte(255);
                },
                (buffer, type) -> {
                    long position = buffer.readLong();
                    float quality = buffer.readFloat();
                    require(buffer.readUnsignedByte() == 0, "reserved node byte changed");
                    return new Node(position, quality, type);
                });
        List<Node> restored = Node.CODEC.decode(legacyNodes.encode(nodes));
        require(legacyNodes.decode(Node.CODEC.encode(restored)).size() == nodes.size(),
                "new node payload changed legacy framing");
        for (int i = 0; i < nodes.size(); i++) {
            Node expected = nodes.get(i);
            Node actual = restored.get(i);
            require(
                    actual.getPos() == expected.getPos()
                            && actual.getQuality() == expected.getQuality()
                            && actual.getType() == expected.getType(),
                    "confirmed sample changed");
        }
        ChartingService.Request request = new ChartingService.Request(samples, List.of());
        require(
                ChartingService.EDIT
                        .codec()
                        .decode(ChartingService.EDIT.codec().encode(request))
                        .equals(request),
                "chart request did not compose node list and links");
    }

    private static void stagedLinks() throws ReflectiveOperationException {
        BlockPos node = new BlockPos(-290, 70, 610);
        BlockPos sign = new BlockPos(-288, 71, 610);
        LinkRequest link = new LinkRequest(
                sign,
                node,
                new DestinationSettings(
                        DestinationLinkType.DESTINATION,
                        "Temporary destination",
                        DestinationIcon.SIGNPOST,
                        new DestinationSettings.GroupRef(UUID.randomUUID(), "Path"),
                        new BlockPos(1, 64, 2)));
        require(
                LinkRequest.CODEC.decode(LinkRequest.CODEC.encode(link)).equals(link),
                "link request lost editable fields");
        BufferCodec<LinkRequest> packet = new BufferCodec<>(
                (buffer, value) -> new SignLinkRequestC2S(value).write(buffer),
                buffer -> new SignLinkRequestC2S(buffer).linkData());
        require(
                Arrays.equals(packet.encode(link), LinkRequest.CODEC.encode(link)),
                "standalone packet diverged from shared link codec");
        require(packet.decode(packet.encode(link)).equals(link), "standalone packet lost link settings");
        ChartingService.Request request = new ChartingService.Request(List.of(), List.of(link));
        require(
                ChartingService.EDIT
                        .codec()
                        .decode(ChartingService.EDIT.codec().encode(request))
                        .equals(request),
                "chart request lost typed link fields");
        rejects(() -> LinkRequest.CODEC.decode(Arrays.copyOf(LinkRequest.CODEC.encode(link), 10)));
        rejects(() -> DestinationSettings.CODEC.encode(link.settings().withName("x".repeat(65))));
        rejects(() -> DestinationSettings.CODEC.encode(
                link.settings().withGroup(new DestinationSettings.GroupRef(UUID.randomUUID(), "x".repeat(65)))));
        walkingBudget(link);
        ChartingSession charting = new ChartingSession();

        require(!charting.stageLink(Level.OVERWORLD, link), "confirmed-node link was incorrectly staged without a pending node");
        charting.addSample(new ChartingSample(node, 1F));
        require(charting.stageLink(Level.OVERWORLD, link), "temporary-node link was not staged for chart submission");
        require(charting.getLinkForSign(sign).orElseThrow().equals(link), "staged link was not retained");
        // Drive the submission boundary without opening a client connection.
        var field = ChartingSession.class.getDeclaredField("edit");
        field.setAccessible(true);
        EditSession<?> edit = (EditSession<?>) field.get(charting);
        UUID requestId = UUID.randomUUID();
        edit.submitted(requestId);
        require(charting.isPending() && !charting.isActive(), "pending chart exposed as editable");
        charting.addSample(new ChartingSample(sign, 1F));
        charting.stageLink(Level.OVERWORLD, new LinkRequest(sign, node, link.settings().withName("Overwritten")));
        charting.removeStagedLink(sign);
        require(node.equals(charting.lastNodePos()) && !charting.hasEnoughNodes() && charting.getLinks().equals(List.of(link)),
                "pending samples or links were mutated");
        edit.acknowledge(requestId, false);
        require(!charting.isPending() && charting.isActive(), "rejected chart cannot be edited again");
        require(charting.removeStagedLink(sign), "temporary unlink was not handled locally");
        require(charting.getLinkForSign(sign).isEmpty(), "temporary unlink left the record staged");
        require(!charting.removeStagedLink(sign), "missing staged link suppressed a server unlink");
    }

    private static void walkingBudget(LinkRequest link) throws ReflectiveOperationException {
        var check = ChartingSession.class.getDeclaredMethod("fitsWalkingSample", ResourceKey.class, ChartingSample.class);
        check.setAccessible(true);
        var chart = new ChartingSession();
        var sample = new ChartingSample(link.nodePos(), 1f);
        for (int i = 1; i <= 1700; i++) {
            if (i == 1500) require(chart.stageLink(Level.OVERWORLD, link), "link did not fit before the limit");
            boolean fits = (boolean) check.invoke(chart, Level.OVERWORLD, sample);
            if (i >= 1600) {
                var request = new ChartingService.Request(Collections.nCopies(i, sample.commitNode()), List.of(link));
                require(fits == NetworkEdits.fits(ChartingService.EDIT, Level.OVERWORLD, request), "incorrect chart budget at " + i);
            }
            if (!fits) {
                require(i > 1600, "chart truncated early");
                chart.removeStagedLink(link.signPos());
                require((boolean) check.invoke(chart, Level.OVERWORLD, sample), "removing a link did not free space");
                return;
            }
            chart.addSample(sample);
        }
        throw new AssertionError("walking chart exceeded edit packet budget");
    }

    private static void groupSelection() {
        UUID id = UUID.randomUUID();
        var selected = new DestinationSettings.GroupRef(id, "Nether Path");
        for (DestinationSettings.GroupRef option : java.util.Arrays.asList(null, selected)) {
            DestinationSettings settings = new DestinationSettings(
                    DestinationLinkType.DESTINATION, "Destination", DestinationIcon.SIGNPOST, option, null);
            require(
                    DestinationSettings.CODEC
                            .decode(DestinationSettings.CODEC.encode(settings))
                            .equals(settings),
                    "group selection did not roundtrip");
        }

        var mutation = net.rasanovum.viaromana.network.packets.GroupMutationC2S.create(
                id,
                null,
                "Europa",
                net.rasanovum.viaromana.api.group.GroupEmblem.defaultEmblem(),
                net.rasanovum.viaromana.api.group.Group.Governance.PROTECTED);
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            mutation.write(buf);
            var decoded = new net.rasanovum.viaromana.network.packets.GroupMutationC2S(buf);
            require(mutation.equals(decoded), "GroupMutationC2S roundtrip mismatch");
        } finally {
            buf.release();
        }
    }

    private static void bannerItemExtraction() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        BannerEmblemSupport.register();
        ItemStack red = new ItemStack(Items.RED_BANNER);
        require(GroupEmblem.extractFromItem(red).orElseThrow().equals(GroupEmblem.banner(DyeColor.RED, List.of())),
                "plain colored banner did not extract");
        ResourceLocation id = ResourceLocation.parse("minecraft:stripe_middle");
        var pattern = new BannerPattern(id, "block.minecraft.banner.stripe_middle");
        red.set(DataComponents.BANNER_PATTERNS, new BannerPatternLayers(List.of(
                new BannerPatternLayers.Layer(Holder.direct(pattern), DyeColor.WHITE))));
        require(GroupEmblem.extractFromItem(red).orElseThrow().equals(GroupEmblem.banner(DyeColor.RED, List.of(
                new GroupEmblem.BannerLayer(id, DyeColor.WHITE)))), "patterned banner did not extract");
        require(GroupEmblem.extractFromItem(new ItemStack(Items.STICK)).isEmpty(), "non-banner extracted");
    }

    private static void rejects(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException expected) {
            return;
        }
        throw new AssertionError("Malformed codec input was accepted");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
