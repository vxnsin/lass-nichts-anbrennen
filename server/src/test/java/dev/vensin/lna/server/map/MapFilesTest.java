package dev.vensin.lna.server.map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Static checks for every map file, so broken plans fail the build instead of the server start:
 * consistent row widths, known legend characters, valid references to texts, hazards and items, and objects that
 * face the room: wall-mounted ones need a wall behind them, furniture must not face straight into a wall.
 * Block ids are validated by the server when the map is loaded.
 */
class MapFilesTest {

    private static final Path MAPS = Path.of("../content/maps");
    private static final Path ITEMS = Path.of("../content/items.yml");

    private static final Path MISSIONS = Path.of("../content/missions.yml");

    @TestFactory
    Stream<DynamicTest> mapsAreConsistent() throws IOException {
        Map<String, Object> items = load(ITEMS);
        Map<String, Object> missions = load(MISSIONS);
        try (Stream<Path> files = Files.list(MAPS)) {
            return files.filter(file -> file.toString().endsWith(".yml")).sorted().toList().stream()
                    .map(file -> DynamicTest.dynamicTest(file.getFileName().toString(),
                            () -> check(load(file), items, missions)));
        }
    }

    @SuppressWarnings("unchecked")
    private static void check(Map<String, Object> map, Map<String, Object> items, Map<String, Object> missions) {
        if (map.get("format") instanceof Number format && format.intValue() >= 2) {
            checkExported(map, items, missions);
            return;
        }
        Map<String, Object> legend = (Map<String, Object>) map.get("legend");
        Map<String, Object> texts = (Map<String, Object>) map.getOrDefault("texts", Map.of());
        Map<String, Object> hazards = (Map<String, Object>) map.getOrDefault("hazards", Map.of());
        Map<String, Object> safe = (Map<String, Object>) map.getOrDefault("safe", Map.of());
        List<String> plan = (List<String>) map.get("plan");

        assertFalse(plan.isEmpty(), "plan is empty");
        int width = plan.getFirst().length();
        for (int row = 0; row < plan.size(); row++) {
            String line = plan.get(row);
            assertEquals(width, line.length(), "row " + (row + 1) + " width");
            for (char symbol : line.toCharArray()) {
                assertTrue(legend.containsKey(String.valueOf(symbol)), "row " + (row + 1) + ": '" + symbol + "' not in legend");
            }
        }
        long spawns = legend.entrySet().stream()
                .filter(entry -> entry.getValue() instanceof Map<?, ?> cell && cell.containsKey("spawn"))
                .mapToLong(entry -> plan.stream().mapToLong(line -> line.chars().filter(c -> c == entry.getKey().charAt(0)).count()).sum())
                .sum();
        assertEquals(1, spawns, "exactly one spawn cell");

        for (var entry : legend.entrySet()) {
            String where = "legend '" + entry.getKey() + "'";
            Map<String, Object> cell = entry.getValue() == null ? Map.of() : (Map<String, Object>) entry.getValue();
            if (cell.containsKey("text")) {
                assertTrue(texts.containsKey(cell.get("text")), where + ": unknown text " + cell.get("text"));
            }
            checkReference(where, cell, hazards, safe);
            if (cell.containsKey("mission")) {
                assertTrue(missions.containsKey(cell.get("mission")), where + ": unknown mission " + cell.get("mission"));
            }
            for (Object element : (List<Object>) cell.getOrDefault("objects", List.of())) {
                Map<String, Object> object = (Map<String, Object>) element;
                assertTrue(items.containsKey(object.get("id")), where + ": unknown item " + object.get("id"));
                checkReference(where, object, hazards, safe);
            }
        }
        checkFacings(plan, legend, items);
    }

    /** Maps exported by the editor: the loader checks the structure, here only the references to other files. */
    @SuppressWarnings("unchecked")
    private static void checkExported(Map<String, Object> map, Map<String, Object> items, Map<String, Object> missions) {
        Map<String, Object> hazards = (Map<String, Object>) map.getOrDefault("hazards", Map.of());
        Map<String, Object> safe = (Map<String, Object>) map.getOrDefault("safe", Map.of());
        for (Object element : (List<Object>) map.getOrDefault("objects", List.of())) {
            Map<String, Object> object = (Map<String, Object>) element;
            assertTrue(items.containsKey(object.get("id")), "unknown item " + object.get("id"));
            checkReference("object " + object.get("id"), object, hazards, safe);
        }
        for (Object element : (List<Object>) map.getOrDefault("marks", List.of())) {
            checkReference("mark", (Map<String, Object>) element, hazards, safe);
        }
        for (Object element : (List<Object>) map.getOrDefault("missions", List.of())) {
            Object mission = ((Map<String, Object>) element).get("mission");
            assertTrue(missions.containsKey(mission), "unknown mission " + mission);
        }
    }

    private static final Map<String, int[]> DIRECTIONS = Map.of(
            "north", new int[] {0, -1}, "east", new int[] {1, 0}, "south", new int[] {0, 1}, "west", new int[] {-1, 0});

    @SuppressWarnings("unchecked")
    private static void checkFacings(List<String> plan, Map<String, Object> legend, Map<String, Object> items) {
        for (int z = 0; z < plan.size(); z++) {
            for (int x = 0; x < plan.get(z).length(); x++) {
                Map<String, Object> cell = cell(plan, legend, x, z);
                for (Object element : (List<Object>) cell.getOrDefault("objects", List.of())) {
                    Map<String, Object> object = (Map<String, Object>) element;
                    int[] front = DIRECTIONS.get(String.valueOf(object.get("facing")));
                    if (front == null) {
                        continue;
                    }
                    String where = "'" + plan.get(z).charAt(x) + "' at column " + (x + 1) + ", row " + (z + 1) + ": "
                            + object.get("id") + " facing " + object.get("facing");
                    Map<String, Object> behind = cell(plan, legend, x - front[0], z - front[1]);
                    Map<String, Object> ahead = cell(plan, legend, x + front[0], z + front[1]);
                    if (Boolean.TRUE.equals(object.get("prop"))) {
                        continue;
                    }
                    if ("wall".equals(mountOf(items, (String) object.get("id")))) {
                        // Above a door the frame counts as wall; a sign on a post (pillar in the same cell) needs none.
                        assertTrue(behind.containsKey("wall") || behind.containsKey("door") || cell.containsKey("pillar"),
                                where + " hangs on a wall, but there is no wall behind it");
                    } else {
                        assertFalse(ahead.containsKey("wall") || ahead.containsKey("door"),
                                where + " faces straight into a wall");
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cell(List<String> plan, Map<String, Object> legend, int x, int z) {
        if (z < 0 || z >= plan.size() || x < 0 || x >= plan.get(z).length()) {
            return Map.of("wall", List.of());
        }
        Object cell = legend.get(String.valueOf(plan.get(z).charAt(x)));
        return cell == null ? Map.of() : (Map<String, Object>) cell;
    }

    /** Same rule as the server: an explicit {@code mount} property, otherwise signs hang on walls. */
    @SuppressWarnings("unchecked")
    private static String mountOf(Map<String, Object> items, String id) {
        Map<String, Object> item = (Map<String, Object>) items.getOrDefault(id, Map.of());
        Map<String, Object> properties = (Map<String, Object>) item.getOrDefault("properties", Map.of());
        if (properties.get("mount") != null) {
            return String.valueOf(properties.get("mount"));
        }
        return ((List<Object>) item.getOrDefault("tags", List.of())).contains("sign") ? "wall" : "floor";
    }

    private static void checkReference(String where, Map<String, Object> entry, Map<String, Object> hazards,
                                       Map<String, Object> safe) {
        if (entry.containsKey("hazard")) {
            assertTrue(hazards.containsKey(entry.get("hazard")), where + ": unknown hazard " + entry.get("hazard"));
        }
        if (entry.containsKey("safe")) {
            assertTrue(safe.containsKey(entry.get("safe")), where + ": unknown safe entry " + entry.get("safe"));
        }
    }

    private static Map<String, Object> load(Path file) throws IOException {
        try (Reader reader = Files.newBufferedReader(file)) {
            return new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
        }
    }
}
