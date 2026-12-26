package net.rasanovum.nexus.minecraft;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.rasanovum.nexus.*;

public final class NodeEffectsTest {
    private static final class Sample extends NetworkNode {
        Sample(int x) {
            super(PackedPosition.of(x, 64, 0));
        }

        public Sample detached() {
            return new Sample(PackedPosition.x(getPos()));
        }
    }

    private static final class Effect implements NodeEffect<Sample> {
        final List<String> calls = new ArrayList<>();
        double radius = 4;
        boolean failReset;

        public ResourceLocation id() { return new ResourceLocation("test:effect"); }
        public double radius() { return radius; }
        public void onEnter(Context<Sample> context) { calls.add("enter:" + context.entity().name); }
        public void onTick(Context<Sample> context) { calls.add("tick:" + context.entity().name); }
        public void onExit(Entity entity) { calls.add("exit:" + entity.name); }
        public void onReset(Entity entity) {
            calls.add("reset:" + entity.name);
            if (failReset) {
                failReset = false;
                throw new IllegalStateException("retry reset");
            }
        }

        void expect(String... expected) {
            if (!calls.equals(List.of(expected))) {
                throw new AssertionError("Expected " + List.of(expected) + ", got " + calls);
            }
            calls.clear();
        }
    }

    public static void main(String[] args) {
        NetworkGraph<Sample> graph = new NetworkGraph<>(new NetworkDefinition<>("test:effects", node -> true));
        graph.connectPath(List.of(new Sample(8), new Sample(9)), node -> Map.of());
        NodeEffects<Sample> effects = new NodeEffects<>();
        Effect effect = new Effect();
        effects.register(effect);
        ServerPlayer a = new ServerPlayer("a");
        ServerPlayer b = new ServerPlayer("b");
        Entity cart = new Entity("cart");
        effects.tick(graph, a);
        effect.expect();
        effect.radius = 10;
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a");
        effects.tick(graph, a);
        effect.expect("tick:a");
        a.vehicle = cart;
        effects.tick(graph, a);
        effect.expect("exit:a", "enter:cart", "tick:cart");
        a.vehicle = null;
        effects.tick(graph, a);
        effect.expect("exit:cart", "enter:a", "tick:a");
        a.position = new BlockPos(40, 64, 0);
        effects.tick(graph, a);
        effects.tick(graph, a);
        effect.expect("exit:a");
        a.position = new BlockPos(0, 64, 0);
        a.vehicle = cart;
        b.vehicle = cart;
        effects.tick(graph, a);
        effects.tick(graph, b);
        effect.expect("enter:cart", "tick:cart", "enter:cart", "tick:cart");
        a.vehicle = null;
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a");
        a.vehicle = cart;
        effects.tick(graph, a);
        effect.expect("exit:a", "enter:cart", "tick:cart");
        effects.reset(a);
        effects.tick(graph, b);
        effect.expect("tick:cart");
        effects.reset(b);
        effect.expect("reset:cart");

        a.vehicle = null;
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a");
        ServerPlayer replacement = new ServerPlayer("replacement", a.getUUID(), a.level);
        effects.tick(graph, replacement);
        effect.expect("exit:a", "enter:replacement", "tick:replacement");
        effects.reset(a);
        effect.expect();
        replacement.alive = false;
        effects.tick(graph, replacement);
        effects.tick(graph, replacement);
        effect.expect("reset:replacement");
        replacement.alive = true;
        effects.tick(graph, replacement);
        effects.reset(replacement);
        effect.expect("enter:replacement", "tick:replacement", "reset:replacement");

        effects.tick(graph, a);
        effect.radius = Double.NaN;
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a", "exit:a");
        effect.radius = 10;
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a");
        effect.failReset = true;
        try {
            effects.reset(a);
            throw new AssertionError("Expected reset failure");
        } catch (IllegalStateException expected) {
        }
        effects.reset(a);
        effect.expect("reset:a", "reset:a");
        effects.tick(graph, a);
        effects.clear();
        effect.expect("enter:a", "tick:a", "reset:a");
        effects.tick(graph, a);
        graph.clear();
        effects.tick(graph, a);
        effects.tick(graph, a);
        effect.expect("enter:a", "tick:a", "exit:a");
        System.out.println("NodeEffectsTest passed: shared vehicles, respawn, death, live radius, reset retry, empty graph");
    }
}
