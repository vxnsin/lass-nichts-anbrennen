package dev.vensin.lna.server.map;

import java.util.List;
import java.util.Map;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;

/**
 * A map as the builder places it, whatever file format it came from. All coordinates are local: x runs west to
 * east, z north to south, y = 0 is the floor layer, so something standing on the floor has y = 1.
 *
 * <p>{@code blocks} is indexed {@code [y][z][x]}; null means nothing is placed there.
 */
public record MapDefinition(
        String id,
        String name,
        int width,
        int depth,
        Block[][][] blocks,
        Pos spawn,
        List<PlacedObject> objects,
        List<Label> labels,
        List<Figure> figures,
        List<MissionCard> cards,
        List<BlockMark> marks,
        List<FireSpot> fires,
        Map<String, String> texts,
        Map<String, Hazard> hazards,
        Map<String, String> safe) {

    /** Number of block layers, floor included. */
    public int layers() {
        return blocks.length;
    }

    public Block block(int x, int y, int z) {
        return y >= 0 && y < blocks.length && z >= 0 && z < depth && x >= 0 && x < width ? blocks[y][z][x] : null;
    }

    /**
     * A custom item put into the map. x and z are its centre, y its bottom; {@code yaw} is the Minecraft yaw of the
     * direction its front faces (0 = south, 90 = west, 180 = north, -90 = east). A non-null {@code collision}
     * overrides the item.
     */
    public record PlacedObject(String id, double x, double y, double z, float yaw, boolean prop, Boolean collision,
                               String hazard, String safe, boolean give) {

        public PlacedObject at(double newX, double newY, double newZ, float newYaw) {
            return new PlacedObject(id, newX, newY, newZ, newYaw, prop, collision, hazard, safe, give);
        }
    }

    /** Floating text from {@code texts}; the position is the bottom centre of the text, facing {@code yaw}. */
    public record Label(String text, double x, double y, double z, float yaw) {}

    /** A standing figure with the skin of a player. */
    public record Figure(String name, double x, double y, double z, float yaw) {}

    /** A mission card lying on top of the block at x, y, z. */
    public record MissionCard(String mission, int x, int y, int z) {}

    /** Makes the block at x, y, z clickable: as a hazard, as a safe thing, or to trigger an action. */
    public record BlockMark(int x, int y, int z, String hazard, String safe, String action) {}

    /** The block cell a mission fire burns in. {@code solution}: null (any suitable extinguisher), "lid" or "valve". */
    public record FireSpot(int x, int y, int z, String fireClass, int order, String title, String hint,
                           String solution) {}

    public record Hazard(String title, String explanation) {}
}
