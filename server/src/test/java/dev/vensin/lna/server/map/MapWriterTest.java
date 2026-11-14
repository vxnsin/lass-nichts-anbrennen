package dev.vensin.lna.server.map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Every map survives an editor export: written in format 2 and read back, nothing may change. */
class MapWriterTest {

    private static final Path MAPS = Path.of("../content/maps");

    @TestFactory
    Stream<DynamicTest> exportKeepsEveryMap() throws IOException {
        try (Stream<Path> files = Files.list(MAPS)) {
            return files.filter(file -> file.toString().endsWith(".yml")).sorted().toList().stream()
                    .map(file -> DynamicTest.dynamicTest(file.getFileName().toString(), () -> roundTrip(file)));
        }
    }

    private static void roundTrip(Path file) throws IOException {
        String id = file.getFileName().toString().replace(".yml", "");
        MapDefinition original;
        try (Reader reader = Files.newBufferedReader(file)) {
            original = MapLoader.parse(id, yaml().load(reader));
        }
        String written = MapWriter.write(original);
        MapDefinition copy = MapLoader.parse(id, yaml().load(written));

        assertEquals(original.name(), copy.name());
        assertEquals(original.width(), copy.width());
        assertEquals(original.depth(), copy.depth());
        assertEquals(original.layers(), copy.layers());
        for (int y = 0; y < original.layers(); y++) {
            for (int z = 0; z < original.depth(); z++) {
                for (int x = 0; x < original.width(); x++) {
                    assertEquals(original.blocks()[y][z][x], copy.blocks()[y][z][x], "block at " + x + "/" + y + "/" + z);
                }
            }
        }
        assertEquals(original.spawn(), copy.spawn());
        assertEquals(original.objects(), copy.objects());
        assertEquals(original.labels(), copy.labels());
        assertEquals(original.figures(), copy.figures());
        assertEquals(original.cards(), copy.cards());
        assertEquals(original.marks(), copy.marks());
        assertEquals(original.fires(), copy.fires());
        assertEquals(original.texts(), copy.texts());
        assertEquals(original.hazards(), copy.hazards());
        assertEquals(original.safe(), copy.safe());
        assertArrayEquals(written.lines().toArray(), MapWriter.write(copy).lines().toArray(), "writing is stable");
    }

    private static Yaml yaml() {
        return new Yaml(new SafeConstructor(new LoaderOptions()));
    }
}
