package net.rasanovum.cartography.map.biome;

//? if >=1.19.2 && <26.3 {
import java.util.*;
import java.util.function.ToIntFunction;
import net.minecraft.world.level.biome.Climate;

public final class ClimateTree {
    public static final int WORDS = BiomeModel.TREE_WORDS;
    private ClimateTree() {}
    /** Flatten the climate index in traversal order so the shader needs no stack. */
    public static <T> int[] export(Climate.ParameterList<T> list, ToIntFunction<T> id) {
        Object index = ClimateCompiler.declaredField(list, 1);
        Object root = ClimateCompiler.declaredField(index, 0);
        List<Integer> words = new ArrayList<>();
        append(root, id, words);
        return words.stream().mapToInt(Integer::intValue).toArray();
    }

    @SuppressWarnings("unchecked")
    private static <T> void append(Object node, ToIntFunction<T> id, List<Integer> words) {
        if (words.size() >= 262144 * WORDS) throw new UnsupportedOperationException("Climate table too large");
        int at = words.size();
        for (var parameter : (Climate.Parameter[]) ClimateCompiler.fieldOfType(node, Climate.Parameter[].class, 0)) {
            long min = parameter.min();
            long max = parameter.max();
            if (min < Short.MIN_VALUE || max > Short.MAX_VALUE) throw new UnsupportedOperationException("Climate parameter outside packed range");
            words.add(((int) min & 65535) | ((int) max << 16));
        }
        Object value = ClimateCompiler.declaredField(node, 0);
        if (value instanceof Object[] children) {
            words.add(-1);
            words.add(0);
            for (Object child : children) append(child, id, words);
        } else {
            int biome = id.applyAsInt((T) value);
            if (biome < 0 || biome > 32767) throw new UnsupportedOperationException("Invalid biome ID");
            words.add(biome);
            words.add(0);
        }
        words.set(at + 8, words.size() / WORDS);
    }
}
//?}
