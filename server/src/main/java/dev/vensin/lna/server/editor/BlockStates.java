package dev.vensin.lna.server.editor;

import java.util.Map;
import java.util.Set;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.utils.Direction;

/**
 * Minestom places blocks in their default state. This picks the state vanilla would choose for the common
 * directional blocks: facing, axis, slab and stair halves, door halves and the attach face of levers and buttons.
 */
final class BlockStates {

    private BlockStates() {}

    /** {@code cursor} is the hit position inside the clicked block (0..1 on each axis). */
    static Block forPlacement(Block block, BlockFace face, Point cursor, Pos player) {
        Map<String, String> properties = block.properties();
        Direction looking = horizontal(player.yaw());
        boolean upperHalf = face == BlockFace.BOTTOM || face != BlockFace.TOP && cursor.y() > 0.5;
        String name = block.name();

        if (properties.containsKey("axis") && Set.of("x", "y", "z").contains(properties.get("axis"))) {
            block = block.withProperty("axis", switch (face) {
                case TOP, BOTTOM -> "y";
                case EAST, WEST -> "x";
                case NORTH, SOUTH -> "z";
            });
        }
        if (name.endsWith("_slab")) {
            block = block.withProperty("type", upperHalf ? "top" : "bottom");
        }
        if (properties.containsKey("face") && properties.containsKey("facing")) { // levers, buttons, grindstones
            return switch (face) {
                case TOP -> block.withProperty("face", "floor").withProperty("facing", name(looking));
                case BOTTOM -> block.withProperty("face", "ceiling").withProperty("facing", name(looking));
                default -> block.withProperty("face", "wall").withProperty("facing", name(face.toDirection()));
            };
        }
        if (properties.containsKey("facing")) {
            block = block.withProperty("facing", facing(block, face, looking));
        }
        if (name.endsWith("_stairs") || name.endsWith("_trapdoor")) {
            block = block.withProperty("half", upperHalf ? "top" : "bottom");
        }
        if (properties.containsKey("half") && "lower".equals(properties.get("half"))
                || properties.containsKey("half") && "upper".equals(properties.get("half"))) {
            block = block.withProperty("half", "lower");
        }
        return block;
    }

    /** True for blocks that need a second block above them (doors, tall plants). */
    static boolean twoTall(Block block) {
        return "lower".equals(block.properties().get("half"));
    }

    private static String facing(Block block, BlockFace face, Direction looking) {
        String name = block.name();
        boolean vertical = block.properties().get("facing") != null
                && isAllowed(block, "up");
        if (vertical) { // observers, pistons, dispensers, barrels: front towards the clicked face
            return name(face.toDirection());
        }
        if (name.endsWith("_wall_sign") || name.endsWith("ladder") || name.endsWith("_wall_torch")
                || name.endsWith("_wall_banner") || name.endsWith("_wall_head") || name.endsWith("_wall_skull")) {
            return face == BlockFace.TOP || face == BlockFace.BOTTOM ? name(opposite(looking)) : name(face.toDirection());
        }
        if (name.endsWith("_stairs") || name.endsWith("_door") || name.endsWith("_fence_gate") || name.endsWith("_bed")) {
            return name(looking);
        }
        if (name.endsWith("_trapdoor")) {
            return face == BlockFace.TOP || face == BlockFace.BOTTOM ? name(opposite(looking)) : name(face.toDirection());
        }
        // Chests, furnaces, crafters, carved pumpkins and the like show their front to the player.
        return name(opposite(looking));
    }

    private static boolean isAllowed(Block block, String facing) {
        try {
            block.withProperty("facing", facing);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static Direction horizontal(float yaw) {
        float normalized = ((yaw % 360) + 360) % 360;
        if (normalized >= 45 && normalized < 135) {
            return Direction.WEST;
        }
        if (normalized >= 135 && normalized < 225) {
            return Direction.NORTH;
        }
        if (normalized >= 225 && normalized < 315) {
            return Direction.EAST;
        }
        return Direction.SOUTH;
    }

    private static Direction opposite(Direction direction) {
        return direction.opposite();
    }

    private static String name(Direction direction) {
        return direction.name().toLowerCase();
    }
}
