package dev.vensin.lna.server.editor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import org.junit.jupiter.api.Test;

class BlockStatesTest {

    /** Yaw 180 = looking north. */
    private static final Pos LOOKING_NORTH = new Pos(0, 0, 0, 180, 0);
    private static final Vec LOWER = new Vec(0.5, 0.2, 0.5);
    private static final Vec UPPER = new Vec(0.5, 0.8, 0.5);

    @Test
    void stairsFaceAwayFromThePlayerAndFlipWhenPlacedHigh() {
        Block low = BlockStates.forPlacement(Block.OAK_STAIRS, BlockFace.SOUTH, LOWER, LOOKING_NORTH);
        assertEquals("north", low.getProperty("facing"));
        assertEquals("bottom", low.getProperty("half"));
        Block high = BlockStates.forPlacement(Block.OAK_STAIRS, BlockFace.SOUTH, UPPER, LOOKING_NORTH);
        assertEquals("top", high.getProperty("half"));
    }

    @Test
    void slabsGoUpWhenClickedFromBelowOrHigh() {
        assertEquals("bottom", BlockStates.forPlacement(Block.OAK_SLAB, BlockFace.TOP, LOWER, LOOKING_NORTH).getProperty("type"));
        assertEquals("top", BlockStates.forPlacement(Block.OAK_SLAB, BlockFace.BOTTOM, LOWER, LOOKING_NORTH).getProperty("type"));
        assertEquals("top", BlockStates.forPlacement(Block.OAK_SLAB, BlockFace.EAST, UPPER, LOOKING_NORTH).getProperty("type"));
    }

    @Test
    void logsFollowTheClickedFace() {
        assertEquals("y", BlockStates.forPlacement(Block.OAK_LOG, BlockFace.TOP, LOWER, LOOKING_NORTH).getProperty("axis"));
        assertEquals("x", BlockStates.forPlacement(Block.OAK_LOG, BlockFace.EAST, LOWER, LOOKING_NORTH).getProperty("axis"));
    }

    @Test
    void furnacesShowTheirFrontAndDoorsStartAtTheLowerHalf() {
        assertEquals("south", BlockStates.forPlacement(Block.FURNACE, BlockFace.TOP, LOWER, LOOKING_NORTH).getProperty("facing"));
        Block door = BlockStates.forPlacement(Block.OAK_DOOR, BlockFace.TOP, LOWER, LOOKING_NORTH);
        assertEquals("north", door.getProperty("facing"));
        assertTrue(BlockStates.twoTall(door));
    }

    @Test
    void leversAttachToTheClickedWall() {
        Block lever = BlockStates.forPlacement(Block.LEVER, BlockFace.WEST, LOWER, LOOKING_NORTH);
        assertEquals("wall", lever.getProperty("face"));
        assertEquals("west", lever.getProperty("facing"));
        assertEquals("floor", BlockStates.forPlacement(Block.LEVER, BlockFace.TOP, LOWER, LOOKING_NORTH).getProperty("face"));
    }

    @Test
    void barrelsFaceTheClickedSide() {
        assertEquals("up", BlockStates.forPlacement(Block.BARREL, BlockFace.TOP, LOWER, LOOKING_NORTH).getProperty("facing"));
    }

    @Test
    void slugsAreReadableKeys() {
        assertEquals("fluchtweg_zugestellt", MapEditor.slug("Fluchtweg zugestellt!"));
        assertEquals("heizluefter_neben_papier", MapEditor.slug("Heizlüfter neben Papier"));
    }
}
