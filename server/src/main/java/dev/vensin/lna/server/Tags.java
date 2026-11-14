package dev.vensin.lna.server;

import net.minestom.server.tag.Tag;

public final class Tags {

    public static final Tag<String> ITEM_ID = Tag.String("lna_id");
    public static final Tag<String> FURNITURE_ID = Tag.String("lna_furniture");
    /** Number of barrier blocks above the hitbox base. */
    public static final Tag<Integer> FURNITURE_CELLS = Tag.Integer("lna_cells");
    public static final Tag<String> MAP = Tag.String("lna_map");
    public static final Tag<String> HAZARD = Tag.String("lna_hazard");
    public static final Tag<String> SAFE = Tag.String("lna_safe");
    public static final Tag<String> GIVE = Tag.String("lna_give");
    public static final Tag<String> ACTION = Tag.String("lna_action");
    public static final Tag<String> MISSION = Tag.String("lna_mission");
    public static final Tag<String> NPC = Tag.String("lna_npc");
    public static final Tag<Integer> FILL = Tag.Integer("lna_fill");
    /** On an instance: it belongs to the map editor, so game rules and lobby clicks do not apply there. */
    public static final Tag<Boolean> EDITOR = Tag.Boolean("lna_editor");
    /** On an item: the editor tool it is ("menu", "select", ..., "place", "marker:fire", ...). */
    public static final Tag<String> EDITOR_TOOL = Tag.String("lna_editor_tool");
    /** On an editor place item: the custom item id it puts down. */
    public static final Tag<String> EDITOR_PLACE = Tag.String("lna_editor_place");

    private Tags() {}
}
