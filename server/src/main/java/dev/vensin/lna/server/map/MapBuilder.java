package dev.vensin.lna.server.map;

import dev.vensin.lna.server.Tags;
import dev.vensin.lna.server.furniture.Furniture;
import dev.vensin.lna.server.furniture.Furniture.Placement;
import dev.vensin.lna.server.item.CustomItem;
import dev.vensin.lna.server.item.Items;
import dev.vensin.lna.server.lang.Messages;
import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import dev.vensin.lna.server.mission.MissionInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.entity.Entity;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.block.Block;

/**
 * Places a map with its north-west floor corner at the given origin. The single place methods are also used by the
 * editor, which keeps the entities they return to move or remove them later.
 */
public final class MapBuilder {

    private final Furniture furniture;
    private final Items items;
    private final Messages messages;
    private final Map<String, MissionInfo> missions;
    private final Map<Entity, Map<String, Entity>> labels = new LinkedHashMap<>();
    private final List<String> warnings = new ArrayList<>();

    public MapBuilder(Furniture furniture, Items items, Messages messages, Map<String, MissionInfo> missions) {
        this.furniture = furniture;
        this.items = items;
        this.messages = messages;
        this.missions = missions;
    }

    /** Mission card hitboxes and their titles by language, for the hover labels in the lobby. */
    public Map<Entity, Map<String, Entity>> labels() {
        return labels;
    }

    public List<String> warnings() {
        return warnings;
    }

    public Furniture furniture() {
        return furniture;
    }

    public PlacedMap build(Instance instance, MapDefinition map, int x0, int y0, int z0) {
        loadChunks(instance, x0 - 1, z0 - 1, map.width() + 2, map.depth() + 2);
        Point origin = new Pos(x0, y0, z0);
        placeBlocks(instance, map, origin);
        map.objects().forEach(object -> placeObject(instance, map, origin, object));
        map.marks().forEach(mark -> placeMark(instance, map.id(), origin, mark));
        map.cards().forEach(card -> placeCard(instance, map.id(), origin, card));
        map.figures().forEach(figure -> placeFigure(instance, map.id(), origin, figure));
        map.labels().forEach(label -> placeLabel(instance, map, origin, label));
        Pos spawn = map.spawn().add(x0, y0, z0);
        return new PlacedMap(map.id(), x0, y0, z0, map.width(), map.depth(), map.layers(), spawn);
    }

    public void placeBlocks(Instance instance, MapDefinition map, Point origin) {
        for (int y = 0; y < map.layers(); y++) {
            for (int z = 0; z < map.depth(); z++) {
                for (int x = 0; x < map.width(); x++) {
                    Block block = map.blocks()[y][z][x];
                    if (block != null) {
                        instance.setBlock(origin.blockX() + x, origin.blockY() + y, origin.blockZ() + z, block);
                    }
                }
            }
        }
    }

    /** Returns the hitbox of the object, or empty for an unknown item id. */
    public Optional<Entity> placeObject(Instance instance, MapDefinition map, Point origin, PlacedObject object) {
        Optional<CustomItem> item = items.get(object.id());
        if (item.isEmpty()) {
            warnings.add(map.id() + ": unknown item " + object.id());
            return Optional.empty();
        }
        Placement placement = furniture.placementOf(item.get(), object.prop());
        if (object.collision() != null) {
            placement = new Placement(placement.mount(), placement.width(), placement.height(), object.collision());
        }
        Entity hitbox = furniture.placeAt(instance, item.get(), origin.x() + object.x(), origin.y() + object.y(),
                origin.z() + object.z(), object.yaw(), placement);
        tag(hitbox, map.id(), object.hazard(), object.safe());
        if (object.give()) {
            hitbox.setTag(Tags.GIVE, object.id());
        }
        return Optional.of(hitbox);
    }

    public Entity placeMark(Instance instance, String mapId, Point origin, BlockMark mark) {
        Entity marker = furniture.placeMarker(instance, origin.blockX() + mark.x(), origin.blockY() + mark.y(),
                origin.blockZ() + mark.z());
        tag(marker, mapId, mark.hazard(), mark.safe());
        if (mark.action() != null) {
            marker.setTag(Tags.ACTION, mark.action());
        }
        return marker;
    }

    /** The icon, one title per language and the hitbox, which is also the key in {@link #labels()}. */
    public List<Entity> placeCard(Instance instance, String mapId, Point origin, MissionCard card) {
        MissionInfo info = missions.get(card.mission());
        if (info == null) {
            warnings.add(mapId + ": unknown mission " + card.mission());
            return List.of();
        }
        double x = origin.blockX() + card.x() + 0.5;
        double top = origin.blockY() + card.y() + 1;
        double z = origin.blockZ() + card.z() + 0.5;
        List<Entity> entities = new ArrayList<>();
        items.get(info.icon()).ifPresent(icon -> entities.add(MapObjects.flatIcon(instance, new Pos(x, top + 0.15, z),
                items.create(icon), 0.55f, mapId)));
        Map<String, Entity> titles = new LinkedHashMap<>();
        for (String language : List.of(Messages.GERMAN, Messages.ENGLISH)) {
            Entity title = MapObjects.text(instance, new Pos(x, top + 0.5, z),
                    messages.text(language, info.available() ? "mission.card-open" : "mission.card-closed",
                            Placeholder.unparsed("number", String.valueOf(info.number())),
                            Placeholder.unparsed("title", info.title())),
                    0.55f, 200, MapObjects.argb(150, 10, 10, 15), true, mapId);
            titles.put(language, title);
            entities.add(title);
        }
        Entity hitbox = furniture.placeMarker(instance, origin.blockX() + card.x(), origin.blockY() + card.y(),
                origin.blockZ() + card.z());
        hitbox.setTag(Tags.MAP, mapId);
        hitbox.setTag(Tags.MISSION, card.mission());
        labels.put(hitbox, titles);
        entities.add(hitbox);
        return entities;
    }

    public Entity placeFigure(Instance instance, String mapId, Point origin, Figure figure) {
        return MapObjects.figure(instance, new Pos(origin.x() + figure.x(), origin.y() + figure.y(),
                origin.z() + figure.z(), figure.yaw(), 0), figure.name(), mapId);
    }

    public Entity placeLabel(Instance instance, MapDefinition map, Point origin, Label label) {
        String text = map.texts().getOrDefault(label.text(), label.text());
        return placeText(instance, map.id(), new Pos(origin.x() + label.x(), origin.y() + label.y(),
                origin.z() + label.z(), label.yaw(), 0), MiniMessage.miniMessage().deserialize(text));
    }

    public Entity placeText(Instance instance, String mapId, Pos position, Component text) {
        return MapObjects.text(instance, position, text, 1f, 260, MapObjects.argb(110, 0, 0, 0), false, mapId);
    }

    /** Removes the hover title registration of a mission card hitbox, e.g. when the editor deletes it. */
    public void forgetCard(Entity hitbox) {
        labels.remove(hitbox);
    }

    private static void tag(Entity hitbox, String mapId, String hazard, String safe) {
        hitbox.setTag(Tags.MAP, mapId);
        if (hazard != null) {
            hitbox.setTag(Tags.HAZARD, hazard);
        }
        if (safe != null) {
            hitbox.setTag(Tags.SAFE, safe);
        }
    }

    public static void loadChunks(Instance instance, int x0, int z0, int width, int depth) {
        for (int cx = Math.floorDiv(x0, 16); cx <= Math.floorDiv(x0 + width, 16); cx++) {
            for (int cz = Math.floorDiv(z0, 16); cz <= Math.floorDiv(z0 + depth, 16); cz++) {
                instance.loadChunk(cx, cz).join();
            }
        }
    }
}
