package dev.vensin.lna.server.map;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minestom.server.instance.block.Block;

/** Small typed accessors for the plain maps and lists SnakeYAML returns, with errors that name the place. */
final class Yamls {

    private Yamls() {}

    @SuppressWarnings("unchecked")
    static Map<String, Object> section(Object value, String where) {
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> result = new LinkedHashMap<>();
            ((Map<Object, Object>) map).forEach((key, item) -> result.put(String.valueOf(key), item));
            return result;
        }
        throw new IllegalArgumentException(where + " must be a section");
    }

    static List<?> list(Object value, String where) {
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list;
        }
        throw new IllegalArgumentException(where + " must be a list");
    }

    static Map<String, String> strings(Object value, String where) {
        Map<String, String> result = new LinkedHashMap<>();
        if (value != null) {
            section(value, where).forEach((key, text) -> result.put(key, String.valueOf(text)));
        }
        return result;
    }

    static String string(Map<String, Object> map, String key, String fallback) {
        Object value = map.get(key);
        return value == null ? fallback : String.valueOf(value);
    }

    static double number(Map<String, Object> map, String key, double fallback) {
        Object value = map.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        throw new IllegalArgumentException(key + " must be a number (is " + value + ")");
    }

    /** A list of three numbers, e.g. {@code at: [3.5, 1, 4.5]}. */
    static double[] point(Object value, String where) {
        List<?> list = list(value, where);
        if (list.size() != 3 || !list.stream().allMatch(Number.class::isInstance)) {
            throw new IllegalArgumentException(where + " must be three numbers [x, y, z]");
        }
        return new double[] {((Number) list.get(0)).doubleValue(), ((Number) list.get(1)).doubleValue(),
                ((Number) list.get(2)).doubleValue()};
    }

    static Block block(Object value) {
        Block block;
        try {
            block = Block.fromState(String.valueOf(value));
        } catch (RuntimeException e) {
            block = null;
        }
        if (block == null) {
            throw new IllegalArgumentException("invalid block '" + value + "'");
        }
        return block;
    }

    static Facing facing(Object value) {
        try {
            return Facing.valueOf(String.valueOf(value).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("facing must be north, east, south or west (is " + value + ")");
        }
    }

    static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalArgumentException(message);
        }
    }
}
