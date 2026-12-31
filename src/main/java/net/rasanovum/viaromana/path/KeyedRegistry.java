package net.rasanovum.viaromana.path;

import java.util.*;
import java.util.function.*;
import net.minecraft.resources.ResourceLocation;
import net.rasanovum.viaromana.ViaRomana;

public final class KeyedRegistry<T> {
    private final Map<ResourceLocation, T> entries = new LinkedHashMap<>();
    private final BoundedKeyWarnings missingKeys = new BoundedKeyWarnings();
    private final String label;
    private final Function<T, ResourceLocation> key;

    public KeyedRegistry(String label, Function<T, ResourceLocation> key) {
        this.label = label;
        this.key = key;
    }

    public T retain(T value, BiPredicate<T, T> equivalent) {
        T previous = entries.putIfAbsent(key.apply(value), value);
        if (previous == null) return value;
        if (!equivalent.test(previous, value)) {
            ViaRomana.LOGGER.warn(
                    "Duplicate {} registration for {} with differing parameters: existing {}, attempted {}. Keeping existing instance.",
                    label, key.apply(value), previous, value);
        }
        return previous;
    }

    public void replace(T value) {
        if (entries.put(key.apply(value), value) != null) {
            ViaRomana.LOGGER.warn("Duplicate {} registration for {}; replacing the previous entry.", label, key.apply(value));
        }
    }

    public void register(T value) {
        if (entries.putIfAbsent(key.apply(value), value) != null) {
            throw new IllegalArgumentException("Duplicate " + label + " " + key.apply(value));
        }
    }

    public T get(ResourceLocation id) {
        return entries.get(id);
    }

    public T getOrFallback(ResourceLocation id, T fallback) {
        T value = get(id);
        if (value != null) return value;
        if (missingKeys.shouldWarn(id)) {
            ViaRomana.LOGGER.warn("Unknown {} key {}, falling back to {}", label, id, key.apply(fallback));
        }
        return fallback;
    }

    public Collection<T> values() {
        return entries.values();
    }

    public List<T> snapshot() {
        return List.copyOf(values());
    }

    public List<T> ordered(Comparator<T> comparator) {
        return values().stream().sorted(comparator.thenComparing(value -> key.apply(value).toString())).toList();
    }
}
