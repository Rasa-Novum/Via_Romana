package net.rasanovum.cartography.map.biome;

//? if >=1.19.2 && <26.3 {
import it.unimi.dsi.fastutil.doubles.DoubleList;
import java.lang.reflect.*;
//? if <1.19.3 {
/*import net.minecraft.core.Registry;
*///?} else {
import net.minecraft.core.registries.BuiltInRegistries;
//?}
import java.util.*;
import net.minecraft.util.CubicSpline;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.*;

/** Only known vanilla density nodes can be translated to shader code. */
public final class ClimateCompiler {
    public final List<Integer> noiseWords = new ArrayList<>();
    private final Map<Object, String> densityNames = new IdentityHashMap<>();
    final Map<Object, String> splineNames = new IdentityHashMap<>();
    final Map<Object, String> noiseNames = new IdentityHashMap<>();
    final StringBuilder declarations = new StringBuilder();
    final StringBuilder assignments = new StringBuilder();
    final StringBuilder noiseFunctions = new StringBuilder();
    final StringBuilder splineFunctions = new StringBuilder();

    // Record order survives remapping even when field names change.
    static Object component(Object value, int index) {
        try {
            var components = value.getClass().getRecordComponents();
            if (components == null || index >= components.length) throw new UnsupportedOperationException("Unexpected record layout");
            var accessor = components[index].getAccessor();
            accessor.setAccessible(true);
            return accessor.invoke(value);
        } catch (ReflectiveOperationException error) {
            throw new UnsupportedOperationException("Cannot read density record", error);
        }
    }

    public static Object fieldOfType(Object value, Class<?> type, int ordinal) {
        return inspectField(value, type, ordinal);
    }

    static Object declaredField(Object value, int ordinal) {
        return inspectField(value, null, ordinal);
    }

    // A null type counts every declared instance field, excluding inherited fields.
    private static Object inspectField(Object value, Class<?> type, int ordinal) {
        for (Class<?> owner = value.getClass(); owner != null; owner = type == null ? null : owner.getSuperclass()) {
            for (Field field : owner.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || type != null && field.getType() != type) continue;
                if (ordinal-- != 0) continue;
                try {
                    field.setAccessible(true);
                    return field.get(value);
                } catch (ReflectiveOperationException error) {
                    throw new UnsupportedOperationException(type == null ? "Unknown climate index" : "Cannot inspect noise table", error);
                }
            }
        }
        throw new UnsupportedOperationException(type == null ? "Unknown climate index layout" : "Missing known field type " + type.getName());
    }
    private static double num(Object node, int index) { return ((Number) component(node, index)).doubleValue(); }
    private String child(Object node, int index) { return density((DensityFunction) component(node, index)); }

    private static String d(double value) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Nonfinite parameter");
        return Double.toString(value) + "lf";
    }

    private static String f(float value) {
        return Float.toString(value);
    }

    private static String fixedScale(double scale) {
        long bits = (long) Math.scalb(scale, 61);
        return "uvec2(" + (bits & 0xffffffffL) + "u," + (bits >>> 32) + "u)";
    }

    private static String position(String world, double x, double y, double z, String shift) {
        // World bounds and shift limits keep both NormalNoise inputs within Q27.37.
        if (!(Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) <= 1.1))
            throw new UnsupportedOperationException("Noise scale outside fixed-point world range");
        return "position(" + world + ",Fixed3(" + fixedScale(x) + "," + fixedScale(y) + "," + fixedScale(z) + ")," + shift + ")";
    }

    private static String type(DensityFunction node) {
        if (node.getClass().getEnclosingClass() != DensityFunctions.class) {
            throw new UnsupportedOperationException("Unsupported density type: " + node.getClass().getName());
        }
        //? if <1.19.3 {
        /*var key = Registry.DENSITY_FUNCTION_TYPES.getKey(node.codec().codec());
        *///?} else {
        var key = BuiltInRegistries.DENSITY_FUNCTION_TYPE.getKey(node.codec().codec());
        //?}
        if (key == null || !key.getNamespace().equals("minecraft")) throw new UnsupportedOperationException("Unknown density codec " + key);
        return key.getPath();
    }

    private static DensityFunction unwrap(DensityFunction node) {
        while (true) {
            if (node instanceof DensityFunctions.HolderHolder holder) {
                node = holder.function().value();
                continue;
            }
            switch (type(node)) {
                case "flat_cache", "cache_2d", "cache_once", "cache_all_in_cell", "interpolated" ->
                        node = (DensityFunction) component(node, 1);
                default -> { return node; }
            }
        }
    }

    private static DensityFunction coordinateFunction(DensityFunctions.Spline.Coordinate coordinate) {
        //? if >=26.2 {
        /*return coordinate.function();
        *///?} else {
        return coordinate.function().value();
        //?}
    }

    public String density(DensityFunction node) {
        node = unwrap(node);
        String previous = densityNames.get(node);
        if (previous != null) return previous;
        if (densityNames.size() > 2048) throw new UnsupportedOperationException("Density graph too large");
        String type = type(node);
        String expr;
        switch (type) {
            case "constant" -> expr = d(num(node, 0));
            case "add", "mul", "min", "max" -> {
                String a = child(node, 1);
                String b = component(node, 2) instanceof DensityFunction other ? density(other) : d(num(node, 4));
                expr = switch (type) {
                    case "add" -> a + "+" + b;
                    case "mul" -> a + "*" + b;
                    default -> type + "(" + a + "," + b + ")";
                };
            }
            case "abs", "square", "cube", "half_negative", "quarter_negative", "squeeze" -> {
                String a = child(node, 1);
                expr = switch (type) {
                    case "abs" -> "abs(" + a + ")";
                    case "square" -> a + "*" + a;
                    case "cube" -> a + "*" + a + "*" + a;
                    case "half_negative" -> "(" + a + ">0.0lf?" + a + ":" + a + "*0.5lf)";
                    case "quarter_negative" -> "(" + a + ">0.0lf?" + a + ":" + a + "*0.25lf)";
                    default -> "squeeze(" + a + ")";
                };
            }
            case "clamp" -> expr = "clamp(" + child(node, 0) + "," + d(num(node, 1)) + "," + d(num(node, 2)) + ")";
            case "range_choice" -> {
                String a = child(node, 0);
                String b = child(node, 3);
                String c = child(node, 4);
                expr = "(" + a + ">=" + d(num(node, 1)) + " && " + a + "<" + d(num(node, 2)) + "?" + b + ":" + c + ")";
            }
            case "shift", "shift_a", "shift_b" -> {
                String pos = switch (type) {
                    case "shift_a" -> "ivec3(world.x,0,world.z)";
                    case "shift_b" -> "ivec3(world.z,world.x,0)";
                    default -> "world";
                };
                expr = noise((DensityFunction.NoiseHolder) component(node, 0)) + "(" + position(pos, .25, .25, .25, "dvec3(0)") + ")*4.0lf";
            }
            case "noise" -> expr = noise((DensityFunction.NoiseHolder) component(node, 0)) + "(" + position("world", num(node, 1), num(node, 2), num(node, 1), "dvec3(0)") + ")";
            case "shifted_noise" -> {
                for (int i = 0; i < 3; i++) {
                    DensityFunction shift = (DensityFunction) component(node, i);
                    if (!(shift.minValue() >= -1_000_000 && shift.maxValue() <= 1_000_000)) {
                        throw new UnsupportedOperationException("Noise shift outside fixed-point world range");
                    }
                }
                expr = noise((DensityFunction.NoiseHolder) component(node, 5)) + "(" + position("world", num(node, 3), num(node, 4), num(node, 3), "dvec3(" + child(node, 0) + "," + child(node, 1) + "," + child(node, 2) + ")") + ")";
            }
            case "y_clamped_gradient" -> expr = "lerpd(clamp((double(world.y)-(" + d(num(node, 0)) + "))/" + d(num(node, 1) - num(node, 0)) + ",0.0lf,1.0lf)," + d(num(node, 2)) + "," + d(num(node, 3)) + ")";
            case "spline" -> expr = "double(" + spline(component(node, 0)) + ")";
            case "blend_alpha" -> expr = "1.0lf";
            case "blend_offset" -> expr = "0.0lf";
            default -> throw new UnsupportedOperationException("Unsupported density node: " + type);
        }
        String name = "df" + densityNames.size();
        densityNames.put(node, name);
        declarations.append("double ").append(name).append(";\n");
        assignments.append(name).append(" = ").append(expr).append(";\n");
        return name;
    }

    private String spline(Object node) {
        if (node instanceof CubicSpline.Constant constant) return f(constant.value());
        String previous = splineNames.get(node);
        if (previous != null) return previous;
        if (!(node instanceof CubicSpline.Multipoint multi))
            throw new UnsupportedOperationException("Unknown spline " + node.getClass());
        Object coordinate = multi.coordinate();
        if (!(coordinate instanceof DensityFunctions.Spline.Coordinate c))
            throw new UnsupportedOperationException("Unknown spline coordinate");
        String x = density(coordinateFunction(c));
        float[] locations = multi.locations();
        float[] derivatives = multi.derivatives();
        String[] values = ((List<?>) multi.values()).stream().map(this::spline).toArray(String[]::new);
        String name = "sp" + splineNames.size();
        StringBuilder code = new StringBuilder("float " + name + "(){float x=float(" + x + ");\n");
        code.append("if(x<")
                .append(f(locations[0]))
                .append(")return extendSpline(x,")
                .append(f(locations[0]))
                .append(',')
                .append(values[0])
                .append(',')
                .append(f(derivatives[0]))
                .append(");\n");
        for (int i = 0; i < locations.length - 1; i++) {
            code.append("if(x<")
                    .append(f(locations[i + 1]))
                    .append(")return cubicSpline(x,")
                    .append(f(locations[i]))
                    .append(',')
                    .append(f(locations[i + 1]))
                    .append(',')
                    .append(values[i])
                    .append(',')
                    .append(values[i + 1])
                    .append(',')
                    .append(f(derivatives[i]))
                    .append(',')
                    .append(f(derivatives[i + 1]))
                    .append(");\n");
        }
        int last = locations.length - 1;
        code.append("return extendSpline(x,")
                .append(f(locations[last]))
                .append(',')
                .append(values[last])
                .append(',')
                .append(f(derivatives[last]))
                .append(");}\n");
        splineFunctions.append(code);
        splineNames.put(node, name + "()");
        return name + "()";
    }

    private String noise(DensityFunction.NoiseHolder holder) {
        NormalNoise normal = holder.noise();
        if (normal == null) throw new IllegalArgumentException("Noise holder has not been seeded");
        String previous = noiseNames.get(normal);
        if (previous != null) return previous;
        String name = "nn" + noiseNames.size();
        int[] a = perlin((PerlinNoise) fieldOfType(normal, PerlinNoise.class, 0));
        int[] b = perlin((PerlinNoise) fieldOfType(normal, PerlinNoise.class, 1));
        int factor = noiseWords.size();
        writeDouble((double) fieldOfType(normal, double.class, 0));
        noiseFunctions.append("double " + name + "(NoisePosition p){return (octaves(" + a[0] + "," + a[1]
                + ",p)+octaves(" + b[0] + "," + b[1] + ",secondPosition(p)))*number(" + factor + ");}\n");
        noiseNames.put(normal, name);
        return name;
    }

    private int[] perlin(PerlinNoise noise) {
        int start = noiseWords.size();
        int count = 0;
        var levels = (ImprovedNoise[]) fieldOfType(noise, ImprovedNoise[].class, 0);
        var amplitudes = (DoubleList) fieldOfType(noise, DoubleList.class, 0);
        double frequency = (double) fieldOfType(noise, double.class, 1);
        double weight = (double) fieldOfType(noise, double.class, 0);
        for (int i = 0; i < levels.length; i++, frequency *= 2, weight /= 2) {
            if (levels[i] == null) continue;
            count++;
            writeDouble(levels[i].xo);
            writeDouble(levels[i].yo);
            writeDouble(levels[i].zo);
            writeDouble(frequency);
            writeDouble(amplitudes.getDouble(i));
            writeDouble(weight);
            for (byte permutation : (byte[]) fieldOfType(levels[i], byte[].class, 0)) noiseWords.add(permutation & 255);
        }
        return new int[] {start, count};
    }

    private void writeDouble(double value) {
        long bits = Double.doubleToRawLongBits(value);
        noiseWords.add((int) bits);
        noiseWords.add((int) (bits >>> 32));
    }

    static double verticalShift(DensityFunction node, int from, int to) {
        return verticalShift(node, from, to, new IdentityHashMap<>());
    }

    static boolean sameDepth(DensityFunction routerDepth, DensityFunction climateDepth) {
        if (routerDepth == climateDepth) return true;
        return routerDepth.mapAll(ClimateCompiler::unwrap).equals(climateDepth.mapAll(ClimateCompiler::unwrap));
    }

    private static double verticalShift(DensityFunction node, int from, int to, Map<DensityFunction, Double> shifts) {
        node = unwrap(node);
        Double previous = shifts.get(node);
        if (previous != null) return previous;
        double shift;
        if (from == to) {
            shift = 0;
        } else {
            shift = switch (type(node)) {
                case "constant", "blend_alpha", "blend_offset", "shift_a", "shift_b" -> 0;
                case "noise" -> num(node, 2) == 0 ? 0 : Double.NaN;
                case "y_clamped_gradient" -> node.compute(new DensityFunction.SinglePointContext(0, to, 0))
                        - node.compute(new DensityFunction.SinglePointContext(0, from, 0));
                case "add" -> childShift(node, 1, from, to, shifts) + childShift(node, 2, from, to, shifts);
                case "mul", "min", "max" -> childShift(node, 1, from, to, shifts) == 0
                        && childShift(node, 2, from, to, shifts) == 0 ? 0 : Double.NaN;
                case "abs", "square", "cube", "half_negative", "quarter_negative", "squeeze" ->
                        childShift(node, 1, from, to, shifts) == 0 ? 0 : Double.NaN;
                case "clamp" -> childShift(node, 0, from, to, shifts) == 0 ? 0 : Double.NaN;
                case "shifted_noise" -> num(node, 4) == 0 && childShift(node, 0, from, to, shifts) == 0
                        && childShift(node, 1, from, to, shifts) == 0 && childShift(node, 2, from, to, shifts) == 0
                        ? 0 : Double.NaN;
                case "spline" -> horizontalSpline(component(node, 0), from, to, shifts) ? 0 : Double.NaN;
                default -> Double.NaN;
            };
        }
        shifts.put(node, shift);
        return shift;
    }

    private static double childShift(DensityFunction node, int index, int from, int to, Map<DensityFunction, Double> shifts) {
        // Constant forms inline the second operand instead of storing a child node.
        return component(node, index) instanceof DensityFunction child ? verticalShift(child, from, to, shifts) : 0;
    }

    private static boolean horizontalSpline(Object node, int from, int to, Map<DensityFunction, Double> shifts) {
        if (node instanceof CubicSpline.Constant) return true;
        if (!(node instanceof CubicSpline.Multipoint multi)
                || !(multi.coordinate() instanceof DensityFunctions.Spline.Coordinate coordinate)) return false;
        return verticalShift(coordinateFunction(coordinate), from, to, shifts) == 0
                && ((List<?>) multi.values()).stream().allMatch(value -> horizontalSpline(value, from, to, shifts));
    }

    private StringBuilder graphSource() {
        return new StringBuilder(declarations).append(noiseFunctions).append(splineFunctions);
    }

    String emitWaterDepth(DensityFunction depth) {
        String name = density(depth);
        return graphSource()
                .append("float evaluateWaterDepth(){\n").append(assignments).append("return ").append(name).append(";}\n").toString();
    }

    public String emit(DensityFunction[] outputs) {
        String[] names = Arrays.stream(outputs).map(this::density).toArray(String[]::new);
        StringBuilder code = graphSource();
        code.append("void evaluateClimate(out int q[7]){\n").append(assignments);
        for (int i = 0; i < names.length; i++)
            code.append("q[").append(i).append("]=int(float(").append(names[i]).append(")*10000.0);\n");
        return code.append("q[6]=0;}\n").toString();
    }
}

//?}
