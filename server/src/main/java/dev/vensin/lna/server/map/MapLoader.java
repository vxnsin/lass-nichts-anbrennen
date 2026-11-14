package dev.vensin.lna.server.map;

import static dev.vensin.lna.server.map.Yamls.block;
import static dev.vensin.lna.server.map.Yamls.check;
import static dev.vensin.lna.server.map.Yamls.list;
import static dev.vensin.lna.server.map.Yamls.number;
import static dev.vensin.lna.server.map.Yamls.point;
import static dev.vensin.lna.server.map.Yamls.section;
import static dev.vensin.lna.server.map.Yamls.string;
import static dev.vensin.lna.server.map.Yamls.strings;

import dev.vensin.lna.server.Content;
import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.FireSpot;
import dev.vensin.lna.server.map.MapDefinition.Hazard;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import org.slf4j.Logger;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Reads content/maps. Two formats: hand-written plans (see {@link GridMaps}) and {@code format: 2}, the block
 * layers and free placements the in-game editor exports (see {@link MapWriter}).
 */
public final class MapLoader {

    private static final String DIRECTORY = "maps";
    static final int BLOCK_FORMAT = 2;
    static final char NOTHING = '.';

    private final Logger logger;

    public MapLoader(Logger logger) {
        this.logger = logger;
    }

    public Map<String, MapDefinition> load(Content content) {
        Map<String, MapDefinition> maps = new TreeMap<>();
        for (String file : content.list(DIRECTORY, ".yml")) {
            String id = file.substring(0, file.length() - ".yml".length());
            try (InputStream in = content.open(DIRECTORY + "/" + file)) {
                read(id, in).ifPresent(map -> maps.put(id, map));
            } catch (IOException e) {
                logger.error("Map {} could not be read: {}", id, e.getMessage());
            }
        }
        return maps;
    }

    private Optional<MapDefinition> read(String id, InputStream in) throws IOException {
        try (Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            return Optional.of(parse(id, new Yaml(new SafeConstructor(new LoaderOptions())).load(reader)));
        } catch (RuntimeException e) {
            logger.error("Map {} skipped: {}", id, e.getMessage());
            return Optional.empty();
        }
    }

    /** Parses one map file's YAML tree; throws IllegalArgumentException with a readable reason. */
    public static MapDefinition parse(String id, Object root) {
        Map<String, Object> yaml = section(root, "root");
        Map<String, String> texts = strings(yaml.get("texts"), "texts");
        Map<String, Hazard> hazards = new LinkedHashMap<>();
        section(yaml.getOrDefault("hazards", Map.of()), "hazards").forEach((key, value) -> {
            Map<String, Object> hazard = section(value, "hazards." + key);
            hazards.put(key, new Hazard(string(hazard, "title", key), string(hazard, "explanation", "")));
        });
        Map<String, String> safe = strings(yaml.get("safe"), "safe");
        return number(yaml, "format", 1) >= BLOCK_FORMAT
                ? parseBlocks(id, yaml, texts, hazards, safe)
                : GridMaps.parse(id, yaml, texts, hazards, safe);
    }

    private static MapDefinition parseBlocks(String id, Map<String, Object> yaml, Map<String, String> texts,
                                             Map<String, Hazard> hazards, Map<String, String> safe) {
        Map<Character, Block> palette = new HashMap<>();
        section(yaml.getOrDefault("palette", Map.of()), "palette").forEach((key, value) -> {
            check(key.length() == 1 && key.charAt(0) != NOTHING, "palette key '" + key + "' must be one character other than '.'");
            palette.put(key.charAt(0), block(value));
        });
        List<?> layerList = list(yaml.get("layers"), "layers");
        check(!layerList.isEmpty(), "layers are empty");
        List<List<String>> layers = new ArrayList<>();
        for (int y = 0; y < layerList.size(); y++) {
            layers.add(list(layerList.get(y), "layer " + y).stream().map(String::valueOf).toList());
        }
        int depth = layers.getFirst().size();
        int width = depth == 0 ? 0 : layers.getFirst().getFirst().length();
        check(depth > 0 && width > 0, "the first layer is empty");
        Block[][][] blocks = new Block[layers.size()][depth][width];
        for (int y = 0; y < layers.size(); y++) {
            List<String> rows = layers.get(y);
            check(rows.size() == depth, "layer " + y + " has " + rows.size() + " rows, expected " + depth);
            for (int z = 0; z < depth; z++) {
                String row = rows.get(z);
                check(row.length() == width, "layer " + y + " row " + (z + 1) + " has " + row.length()
                        + " columns, expected " + width);
                for (int x = 0; x < width; x++) {
                    char symbol = row.charAt(x);
                    if (symbol != NOTHING) {
                        Block block = palette.get(symbol);
                        check(block != null, "layer " + y + " row " + (z + 1) + ": '" + symbol + "' is not in the palette");
                        blocks[y][z][x] = block;
                    }
                }
            }
        }

        Pos spawn = new Pos(width / 2.0, 1, depth / 2.0);
        if (yaml.get("spawn") != null) {
            Map<String, Object> entry = section(yaml.get("spawn"), "spawn");
            double[] at = point(entry.get("at"), "spawn.at");
            spawn = new Pos(at[0], at[1], at[2], (float) number(entry, "yaw", 0), 0);
        }
        List<PlacedObject> objects = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "objects")) {
            double[] at = point(entry.get("at"), "objects.at");
            String objectId = string(entry, "id", null);
            check(objectId != null, "object without id");
            checkReferences("object " + objectId, string(entry, "hazard", null), string(entry, "safe", null), hazards, safe);
            objects.add(new PlacedObject(objectId, at[0], at[1], at[2], (float) number(entry, "yaw", 0),
                    Boolean.TRUE.equals(entry.get("prop")),
                    entry.containsKey("collision") ? Boolean.TRUE.equals(entry.get("collision")) : null,
                    string(entry, "hazard", null), string(entry, "safe", null), Boolean.TRUE.equals(entry.get("give"))));
        }
        List<Label> labels = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "labels")) {
            double[] at = point(entry.get("at"), "labels.at");
            String text = string(entry, "text", null);
            check(text != null && texts.containsKey(text), "label: unknown text " + text);
            labels.add(new Label(text, at[0], at[1], at[2], (float) number(entry, "yaw", 0)));
        }
        List<Figure> figures = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "figures")) {
            double[] at = point(entry.get("at"), "figures.at");
            figures.add(new Figure(string(entry, "name", "vensin"), at[0], at[1], at[2], (float) number(entry, "yaw", 0)));
        }
        List<MissionCard> cards = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "missions")) {
            double[] at = point(entry.get("at"), "missions.at");
            cards.add(new MissionCard(string(entry, "mission", null), (int) at[0], (int) at[1], (int) at[2]));
        }
        List<BlockMark> marks = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "marks")) {
            double[] at = point(entry.get("at"), "marks.at");
            checkReferences("mark", string(entry, "hazard", null), string(entry, "safe", null), hazards, safe);
            marks.add(new BlockMark((int) at[0], (int) at[1], (int) at[2], string(entry, "hazard", null),
                    string(entry, "safe", null), string(entry, "action", null)));
        }
        List<FireSpot> fires = new ArrayList<>();
        for (Map<String, Object> entry : entries(yaml, "fires")) {
            double[] at = point(entry.get("at"), "fires.at");
            fires.add(new FireSpot((int) at[0], (int) at[1], (int) at[2], string(entry, "class", "a"),
                    (int) number(entry, "order", fires.size() + 1), string(entry, "title", "Brand"),
                    string(entry, "hint", ""), string(entry, "solution", null)));
        }
        return new MapDefinition(id, string(yaml, "name", id), width, depth, blocks, spawn, List.copyOf(objects),
                List.copyOf(labels), List.copyOf(figures), List.copyOf(cards), List.copyOf(marks), List.copyOf(fires),
                texts, hazards, safe);
    }

    private static List<Map<String, Object>> entries(Map<String, Object> yaml, String key) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object element : list(yaml.get(key), key)) {
            result.add(section(element, key + " entry"));
        }
        return result;
    }

    static void checkReferences(String where, String hazard, String safe, Map<String, Hazard> hazards,
                                Map<String, String> safeEntries) {
        check(hazard == null || hazards.containsKey(hazard), where + ": unknown hazard " + hazard);
        check(safe == null || safeEntries.containsKey(safe), where + ": unknown safe entry " + safe);
    }
}
