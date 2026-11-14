package dev.vensin.lna.server.map;

import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.FireSpot;
import dev.vensin.lna.server.map.MapDefinition.Hazard;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.instance.block.Block;

/**
 * Writes a map in {@code format: 2}: block layers with a palette plus lists of placed things. One entry per line, so
 * a diff of an edited map stays readable.
 */
public final class MapWriter {

    /** Palette characters, roughly most readable first. '.' is reserved for "nothing". */
    private static final String SYMBOLS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
            + "#%&*+-=?@^~$!;<>()[]{}|/";

    private MapWriter() {}

    public static String write(MapDefinition map) {
        Map<Block, Character> palette = new LinkedHashMap<>();
        for (Block[][] layer : map.blocks()) {
            for (Block[] row : layer) {
                for (Block block : row) {
                    if (block != null && !block.air() && !palette.containsKey(block)) {
                        if (palette.size() >= SYMBOLS.length()) {
                            throw new IllegalStateException("more than " + SYMBOLS.length()
                                    + " different blocks, the palette cannot hold them");
                        }
                        palette.put(block, SYMBOLS.charAt(palette.size()));
                    }
                }
            }
        }

        StringBuilder out = new StringBuilder();
        out.append("# Exported by the in-game editor (/setup-dev). Coordinates are local: x west to east, z north to\n")
                .append("# south, y = 0 is the floor layer. Layers go from the floor up, rows from north to south.\n")
                .append("format: ").append(MapLoader.BLOCK_FORMAT).append('\n')
                .append("name: ").append(quote(map.name())).append('\n')
                .append("size: [").append(map.width()).append(", ").append(map.layers()).append(", ")
                .append(map.depth()).append("]\n\n");

        out.append("spawn: { at: ").append(point(map.spawn().x(), map.spawn().y(), map.spawn().z()))
                .append(", yaw: ").append(number(map.spawn().yaw())).append(" }\n");

        section(out, "objects", map.objects().stream().map(MapWriter::object).toList());
        section(out, "labels", map.labels().stream().map(MapWriter::label).toList());
        section(out, "figures", map.figures().stream().map(MapWriter::figure).toList());
        section(out, "missions", map.cards().stream().map(MapWriter::card).toList());
        section(out, "marks", map.marks().stream().map(MapWriter::mark).toList());
        section(out, "fires", map.fires().stream().map(MapWriter::fire).toList());

        if (!map.texts().isEmpty()) {
            out.append("\ntexts:\n");
            map.texts().forEach((key, text) -> out.append("  ").append(key(key)).append(": ").append(quote(text)).append('\n'));
        }
        if (!map.hazards().isEmpty()) {
            out.append("\nhazards:\n");
            for (Map.Entry<String, Hazard> entry : map.hazards().entrySet()) {
                out.append("  ").append(key(entry.getKey())).append(":\n")
                        .append("    title: ").append(quote(entry.getValue().title())).append('\n')
                        .append("    explanation: ").append(quote(entry.getValue().explanation())).append('\n');
            }
        }
        if (!map.safe().isEmpty()) {
            out.append("\nsafe:\n");
            map.safe().forEach((key, text) -> out.append("  ").append(key(key)).append(": ").append(quote(text)).append('\n'));
        }

        out.append("\npalette:\n");
        palette.forEach((block, symbol) -> out.append("  ").append(quote(String.valueOf(symbol))).append(": ")
                .append(quote(state(block))).append('\n'));
        out.append("\nlayers:\n");
        for (int y = 0; y < map.layers(); y++) {
            out.append("  - # y = ").append(y).append('\n');
            for (int z = 0; z < map.depth(); z++) {
                StringBuilder row = new StringBuilder();
                for (int x = 0; x < map.width(); x++) {
                    Block block = map.blocks()[y][z][x];
                    row.append(block == null || block.air() ? MapLoader.NOTHING : palette.get(block));
                }
                out.append("    - ").append(quote(row.toString())).append('\n');
            }
        }
        return out.toString();
    }

    private static void section(StringBuilder out, String name, List<String> entries) {
        if (entries.isEmpty()) {
            return;
        }
        out.append('\n').append(name).append(":\n");
        entries.forEach(entry -> out.append("  - { ").append(entry).append(" }\n"));
    }

    private static String object(PlacedObject object) {
        StringBuilder entry = new StringBuilder("id: ").append(object.id())
                .append(", at: ").append(point(object.x(), object.y(), object.z()))
                .append(", yaw: ").append(number(object.yaw()));
        if (object.prop()) {
            entry.append(", prop: true");
        }
        if (object.collision() != null) {
            entry.append(", collision: ").append(object.collision());
        }
        if (object.give()) {
            entry.append(", give: true");
        }
        if (object.hazard() != null) {
            entry.append(", hazard: ").append(key(object.hazard()));
        }
        if (object.safe() != null) {
            entry.append(", safe: ").append(key(object.safe()));
        }
        return entry.toString();
    }

    private static String label(Label label) {
        return "text: " + key(label.text()) + ", at: " + point(label.x(), label.y(), label.z())
                + ", yaw: " + number(label.yaw());
    }

    private static String figure(Figure figure) {
        return "name: " + quote(figure.name()) + ", at: " + point(figure.x(), figure.y(), figure.z())
                + ", yaw: " + number(figure.yaw());
    }

    private static String card(MissionCard card) {
        return "mission: " + key(card.mission()) + ", at: " + point(card.x(), card.y(), card.z());
    }

    private static String mark(BlockMark mark) {
        StringBuilder entry = new StringBuilder("at: ").append(point(mark.x(), mark.y(), mark.z()));
        if (mark.hazard() != null) {
            entry.append(", hazard: ").append(key(mark.hazard()));
        }
        if (mark.safe() != null) {
            entry.append(", safe: ").append(key(mark.safe()));
        }
        if (mark.action() != null) {
            entry.append(", action: ").append(key(mark.action()));
        }
        return entry.toString();
    }

    private static String fire(FireSpot fire) {
        StringBuilder entry = new StringBuilder("at: ").append(point(fire.x(), fire.y(), fire.z()))
                .append(", class: ").append(key(fire.fireClass()))
                .append(", order: ").append(fire.order());
        if (fire.solution() != null) {
            entry.append(", solution: ").append(key(fire.solution()));
        }
        entry.append(", title: ").append(quote(fire.title())).append(", hint: ").append(quote(fire.hint()));
        return entry.toString();
    }

    /** Block state as Block.fromState reads it back, e.g. minecraft:oak_stairs[facing=east,half=bottom]. */
    static String state(Block block) {
        if (block.properties().isEmpty()) {
            return block.name();
        }
        StringBuilder state = new StringBuilder(block.name()).append('[');
        block.properties().entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> state.append(entry.getKey()).append('=').append(entry.getValue()).append(','));
        state.setLength(state.length() - 1);
        return state.append(']').toString();
    }

    private static String point(double x, double y, double z) {
        return "[" + number(x) + ", " + number(y) + ", " + number(z) + "]";
    }

    /** Up to 4 decimals, no trailing zeros: 1/16 steps stay exact, 3.5 stays 3.5 and 2.0 becomes 2. */
    public static String number(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(4, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        String text = rounded.toPlainString();
        return text.equals("-0") ? "0" : text;
    }

    /** Plain keys stay unquoted; anything unusual is quoted. */
    private static String key(String value) {
        return value.matches("[a-z0-9_]+") ? value : quote(value);
    }

    /** A double-quoted YAML scalar; JSON escaping is valid YAML. */
    static String quote(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> quoted.append("\\\"");
                case '\\' -> quoted.append("\\\\");
                case '\n' -> quoted.append("\\n");
                case '\t' -> quoted.append("\\t");
                default -> {
                    if (c < 0x20) {
                        quoted.append(String.format("\\u%04x", (int) c));
                    } else {
                        quoted.append(c);
                    }
                }
            }
        }
        return quoted.append('"').toString();
    }
}
