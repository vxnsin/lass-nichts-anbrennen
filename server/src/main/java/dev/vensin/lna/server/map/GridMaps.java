package dev.vensin.lna.server.map;

import static dev.vensin.lna.server.map.Yamls.block;
import static dev.vensin.lna.server.map.Yamls.check;
import static dev.vensin.lna.server.map.Yamls.facing;
import static dev.vensin.lna.server.map.Yamls.list;
import static dev.vensin.lna.server.map.Yamls.number;
import static dev.vensin.lna.server.map.Yamls.section;
import static dev.vensin.lna.server.map.Yamls.string;

import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.FireSpot;
import dev.vensin.lna.server.map.MapDefinition.Hazard;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;

/**
 * Reads the hand-written map format: a text plan where every character is one block column, explained by a legend.
 * The format is documented at the top of content/maps/hub.yml. The result is the same {@link MapDefinition} the
 * editor export produces.
 */
final class GridMaps {

    private record Cell(List<Block> wall, Block floor, boolean roof, Block door, Facing facing, Block block,
                        List<Block> pillar, Facing spawn, String text, String hazard, String safe, String mission,
                        String npc, GridFire fire, String action, List<GridObject> objects) {

        boolean isWall() {
            return !wall.isEmpty();
        }
    }

    private record GridObject(String id, Facing facing, double y, boolean prop, Boolean collision, String hazard,
                              String safe, boolean give) {}

    private record GridFire(String fireClass, int order, int y, String title, String hint, String solution) {}

    private GridMaps() {}

    static MapDefinition parse(String id, Map<String, Object> yaml, Map<String, String> texts,
                               Map<String, Hazard> hazards, Map<String, String> safe) {
        Map<Character, Cell> legend = new LinkedHashMap<>();
        section(yaml.get("legend"), "legend").forEach((key, value) -> {
            check(key.length() == 1, "legend key '" + key + "' must be a single character");
            Cell cell = cell(section(value == null ? Map.of() : value, "legend." + key), "legend '" + key + "'");
            String where = "legend '" + key + "'";
            check(cell.text() == null || texts.containsKey(cell.text()), where + ": unknown text " + cell.text());
            MapLoader.checkReferences(where, cell.hazard(), cell.safe(), hazards, safe);
            cell.objects().forEach(object -> MapLoader.checkReferences(where, object.hazard(), object.safe(), hazards, safe));
            legend.put(key.charAt(0), cell);
        });

        List<String> plan = list(yaml.get("plan"), "plan").stream().map(String::valueOf).toList();
        check(!plan.isEmpty(), "plan is empty");
        int width = plan.getFirst().length();
        for (int z = 0; z < plan.size(); z++) {
            String row = plan.get(z);
            check(row.length() == width, "plan row " + (z + 1) + " has " + row.length() + " columns, expected " + width);
            for (char symbol : row.toCharArray()) {
                check(legend.containsKey(symbol), "plan row " + (z + 1) + ": character '" + symbol + "' is not in the legend");
            }
        }
        int depth = plan.size();
        int height = (int) number(yaml, "height", 4);
        Block floor = block(yaml.getOrDefault("floor", "minecraft:smooth_stone"));
        Block ceiling = yaml.containsKey("ceiling") ? block(yaml.get("ceiling")) : null;
        Block light = yaml.containsKey("light") ? block(yaml.get("light")) : null;
        int spacing = Math.max(1, (int) number(yaml, "light-spacing", 4));
        Cell wallCell = legend.get('#');
        Block frame = yaml.containsKey("frame") ? block(yaml.get("frame"))
                : wallCell != null && wallCell.isWall() ? wallCell.wall().getFirst() : block("minecraft:white_concrete");

        int layers = height + 2;
        for (Cell cell : legend.values()) {
            layers = Math.max(layers, cell.pillar().size() + 1);
        }
        Block[][][] blocks = new Block[layers][depth][width];
        Pos spawn = new Pos(0.5, 1, 0.5);
        List<PlacedObject> objects = new ArrayList<>();
        List<Label> labels = new ArrayList<>();
        List<Figure> figures = new ArrayList<>();
        List<MissionCard> cards = new ArrayList<>();
        List<BlockMark> marks = new ArrayList<>();
        List<FireSpot> fires = new ArrayList<>();

        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                Cell cell = legend.get(plan.get(z).charAt(x));
                blocks[0][z][x] = cell.floor() != null ? cell.floor() : floor;
                if (cell.isWall()) {
                    for (int i = 1; i <= height; i++) {
                        blocks[i][z][x] = cell.wall().get(Math.min(i - 1, cell.wall().size() - 1));
                    }
                } else {
                    if (cell.block() != null) {
                        blocks[1][z][x] = cell.block();
                    }
                    for (int i = 0; i < cell.pillar().size(); i++) {
                        if (!cell.pillar().get(i).air()) {
                            blocks[1 + i][z][x] = cell.pillar().get(i);
                        }
                    }
                }
                if (cell.door() != null) {
                    Block door = cell.door().withProperty("facing", cell.facing().name().toLowerCase());
                    blocks[1][z][x] = door.withProperty("half", "lower");
                    blocks[2][z][x] = door.withProperty("half", "upper");
                    for (int i = 3; i <= height; i++) {
                        blocks[i][z][x] = frame;
                    }
                }
                if (cell.roof() && ceiling != null) {
                    boolean lamp = light != null && !cell.isWall()
                            && x % spacing == spacing / 2 && z % spacing == spacing / 2;
                    blocks[height + 1][z][x] = lamp ? light : ceiling;
                }

                if (cell.spawn() != null) {
                    spawn = new Pos(x + 0.5, 1, z + 0.5, cell.spawn().yaw(), 0);
                }
                for (GridObject object : cell.objects()) {
                    objects.add(new PlacedObject(object.id(), x + 0.5, object.y(), z + 0.5, object.facing().yaw(),
                            object.prop(), object.collision(), object.hazard(), object.safe(), object.give()));
                }
                if (cell.block() != null && (cell.hazard() != null || cell.safe() != null || cell.action() != null
                        || cell.fire() != null)) {
                    marks.add(new BlockMark(x, 1, z, cell.hazard(), cell.safe(), cell.action()));
                }
                if (cell.mission() != null) {
                    cards.add(new MissionCard(cell.mission(), x, 1, z));
                }
                if (cell.npc() != null) {
                    figures.add(new Figure(cell.npc(), x + 0.5, 1, z + 0.5, cell.facing().yaw()));
                }
                if (cell.text() != null) {
                    // Without a figure the text hangs at the back of the cell, on the wall side.
                    double back = cell.npc() != null ? 0 : 0.45;
                    labels.add(new Label(cell.text(), x + 0.5 - cell.facing().dx() * back,
                            cell.npc() != null ? 3.1 : 2.2, z + 0.5 - cell.facing().dz() * back, cell.facing().yaw()));
                }
                if (cell.fire() != null) {
                    GridFire fire = cell.fire();
                    fires.add(new FireSpot(x, fire.y(), z, fire.fireClass(), fire.order(), fire.title(), fire.hint(),
                            fire.solution()));
                }
            }
        }
        return new MapDefinition(id, string(yaml, "name", id), width, depth, blocks, spawn, List.copyOf(objects),
                List.copyOf(labels), List.copyOf(figures), List.copyOf(cards), List.copyOf(marks), List.copyOf(fires),
                texts, hazards, safe);
    }

    private static Cell cell(Map<String, Object> entry, String where) {
        List<GridObject> objects = new ArrayList<>();
        for (Object element : list(entry.get("objects"), where + " objects")) {
            Map<String, Object> object = section(element, where + " object");
            String id = string(object, "id", null);
            check(id != null, where + ": object without id");
            objects.add(new GridObject(
                    id,
                    facing(object.getOrDefault("facing", "north")),
                    number(object, "y", 1),
                    Boolean.TRUE.equals(object.get("prop")),
                    object.containsKey("collision") ? Boolean.TRUE.equals(object.get("collision")) : null,
                    string(object, "hazard", null),
                    string(object, "safe", null),
                    Boolean.TRUE.equals(object.get("give"))));
        }
        return new Cell(
                list(entry.get("wall"), where + " wall").stream().map(Yamls::block).toList(),
                entry.containsKey("floor") ? block(entry.get("floor")) : null,
                !Boolean.FALSE.equals(entry.get("roof")),
                entry.containsKey("door") ? block(entry.get("door")) : null,
                facing(entry.getOrDefault("facing", "south")),
                entry.containsKey("block") ? block(entry.get("block")) : null,
                list(entry.get("pillar"), where + " pillar").stream().map(Yamls::block).toList(),
                entry.containsKey("spawn") ? facing(entry.get("spawn")) : null,
                string(entry, "text", null),
                string(entry, "hazard", null),
                string(entry, "safe", null),
                string(entry, "mission", null),
                string(entry, "npc", null),
                entry.containsKey("fire") ? fire(section(entry.get("fire"), where + " fire")) : null,
                string(entry, "action", null),
                List.copyOf(objects));
    }

    private static GridFire fire(Map<String, Object> fire) {
        return new GridFire(
                string(fire, "class", "a"),
                (int) number(fire, "order", 1),
                (int) number(fire, "y", 1),
                string(fire, "title", "Brand"),
                string(fire, "hint", ""),
                string(fire, "solution", null));
    }
}
