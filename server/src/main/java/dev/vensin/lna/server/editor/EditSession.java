package dev.vensin.lna.server.editor;

import dev.vensin.lna.server.Tags;
import dev.vensin.lna.server.map.MapBuilder;
import dev.vensin.lna.server.map.MapDefinition;
import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.FireSpot;
import dev.vensin.lna.server.map.MapDefinition.Hazard;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.EntityType;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.metadata.display.AbstractDisplayMeta;
import net.minestom.server.entity.metadata.display.TextDisplayMeta;
import net.minestom.server.entity.metadata.other.InteractionMeta;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.block.Block;

/**
 * One player editing one map in a private instance. Blocks live in the instance and are scanned on export; every
 * other part of the map is an {@link Element} that knows its data, its entities and the handle players click.
 */
final class EditSession {

    /** World position of the map's local origin (north-west corner of the floor layer). */
    static final Pos ORIGIN = new Pos(0, 64, 0);
    /** How far around the original map the export looks for blocks. */
    private static final int SCAN_MARGIN = 24;
    private static final int SCAN_BELOW = 4;
    private static final int SCAN_ABOVE = 24;

    record Prompt(String question, Consumer<String> answer) {}

    final Player player;
    final String mapId;
    final InstanceContainer instance;
    final MapBuilder builder;
    String name;
    final int width;
    final int depth;
    final int layers;
    final Map<String, String> texts;
    final Map<String, Hazard> hazards;
    final Map<String, String> safe;
    final List<Element> elements = new ArrayList<>();
    private final Map<Entity, Element> handles = new HashMap<>();
    private final SpawnElement spawn;
    Element selected;
    Prompt prompt;

    EditSession(Player player, MapDefinition map, InstanceContainer instance, MapBuilder builder) {
        this.player = player;
        this.mapId = map.id();
        this.instance = instance;
        this.builder = builder;
        this.name = map.name();
        this.width = map.width();
        this.depth = map.depth();
        this.layers = map.layers();
        this.texts = new LinkedHashMap<>(map.texts());
        this.hazards = new LinkedHashMap<>(map.hazards());
        this.safe = new LinkedHashMap<>(map.safe());
        MapBuilder.loadChunks(instance, ORIGIN.blockX() - SCAN_MARGIN, ORIGIN.blockZ() - SCAN_MARGIN,
                width + 2 * SCAN_MARGIN, depth + 2 * SCAN_MARGIN);
        builder.placeBlocks(instance, map, ORIGIN);
        spawn = new SpawnElement(map.spawn());
        add(spawn);
        map.objects().forEach(object -> add(new ObjectElement(object)));
        map.labels().forEach(label -> add(new LabelElement(label)));
        map.figures().forEach(figure -> add(new FigureElement(figure)));
        map.cards().forEach(card -> add(new CardElement(card)));
        map.marks().forEach(mark -> add(new MarkElement(mark)));
        map.fires().forEach(fire -> add(new FireElement(fire)));
    }

    Pos spawnPosition() {
        return spawn.data.add(ORIGIN);
    }

    void add(Element element) {
        elements.add(element);
        element.show();
    }

    void remove(Element element) {
        element.hide();
        elements.remove(element);
        if (selected == element) {
            selected = null;
        }
    }

    Optional<Element> byHandle(Entity entity) {
        return Optional.ofNullable(handles.get(entity));
    }

    void select(Element element) {
        if (selected != null) {
            selected.highlight(false);
        }
        selected = element;
        if (element != null) {
            element.highlight(true);
        }
    }

    void close() {
        List.copyOf(elements).forEach(Element::hide);
        elements.clear();
    }

    int nextFireOrder() {
        return elements.stream().filter(FireElement.class::isInstance)
                .mapToInt(element -> ((FireElement) element).data.order()).max().orElse(0) + 1;
    }

    /** Local position (relative to {@link #ORIGIN}) of a world point. */
    static Pos local(Point world) {
        return new Pos(world.x() - ORIGIN.x(), world.y() - ORIGIN.y(), world.z() - ORIGIN.z());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Export

    /**
     * Collects everything into a map definition. The block area is the bounding box of all blocks found around the
     * original map (barriers excluded, they belong to furniture) together with all elements; its corner becomes the
     * new origin, so a map can grow in any direction.
     */
    MapDefinition export() {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        int x0 = ORIGIN.blockX();
        int y0 = ORIGIN.blockY();
        int z0 = ORIGIN.blockZ();
        for (int y = y0 - SCAN_BELOW; y < y0 + layers + SCAN_ABOVE; y++) {
            for (int z = z0 - SCAN_MARGIN; z < z0 + depth + SCAN_MARGIN; z++) {
                for (int x = x0 - SCAN_MARGIN; x < x0 + width + SCAN_MARGIN; x++) {
                    if (kept(instance.getBlock(x, y, z))) {
                        minX = Math.min(minX, x);
                        minY = Math.min(minY, y);
                        minZ = Math.min(minZ, z);
                        maxX = Math.max(maxX, x);
                        maxY = Math.max(maxY, y);
                        maxZ = Math.max(maxZ, z);
                    }
                }
            }
        }
        for (Element element : elements) {
            Point anchor = element.anchor().add(ORIGIN);
            minX = Math.min(minX, anchor.blockX());
            minY = Math.min(minY, anchor.blockY() - 1);
            minZ = Math.min(minZ, anchor.blockZ());
            maxX = Math.max(maxX, anchor.blockX());
            maxY = Math.max(maxY, anchor.blockY());
            maxZ = Math.max(maxZ, anchor.blockZ());
        }
        if (minX == Integer.MAX_VALUE) {
            minX = maxX = x0;
            minY = maxY = y0;
            minZ = maxZ = z0;
        }
        int newWidth = maxX - minX + 1;
        int newDepth = maxZ - minZ + 1;
        int newLayers = maxY - minY + 1;
        Block[][][] blocks = new Block[newLayers][newDepth][newWidth];
        for (int y = 0; y < newLayers; y++) {
            for (int z = 0; z < newDepth; z++) {
                for (int x = 0; x < newWidth; x++) {
                    Block block = instance.getBlock(minX + x, minY + y, minZ + z);
                    blocks[y][z][x] = kept(block) ? block : null;
                }
            }
        }
        // Element data is relative to ORIGIN; shift it to the new corner.
        double dx = x0 - minX;
        double dy = y0 - minY;
        double dz = z0 - minZ;
        List<PlacedObject> objects = new ArrayList<>();
        List<Label> labels = new ArrayList<>();
        List<Figure> figures = new ArrayList<>();
        List<MissionCard> cards = new ArrayList<>();
        List<BlockMark> marks = new ArrayList<>();
        List<FireSpot> fires = new ArrayList<>();
        for (Element element : elements) {
            switch (element) {
                case ObjectElement o -> objects.add(o.data.at(o.data.x() + dx, o.data.y() + dy, o.data.z() + dz, o.data.yaw()));
                case LabelElement l -> labels.add(new Label(l.data.text(), l.data.x() + dx, l.data.y() + dy,
                        l.data.z() + dz, l.data.yaw()));
                case FigureElement f -> figures.add(new Figure(f.data.name(), f.data.x() + dx, f.data.y() + dy,
                        f.data.z() + dz, f.data.yaw()));
                case CardElement c -> cards.add(new MissionCard(c.data.mission(), c.data.x() + (int) dx,
                        c.data.y() + (int) dy, c.data.z() + (int) dz));
                case MarkElement m -> marks.add(new BlockMark(m.data.x() + (int) dx, m.data.y() + (int) dy,
                        m.data.z() + (int) dz, m.data.hazard(), m.data.safe(), m.data.action()));
                case FireElement f -> fires.add(new FireSpot(f.data.x() + (int) dx, f.data.y() + (int) dy,
                        f.data.z() + (int) dz, f.data.fireClass(), f.data.order(), f.data.title(), f.data.hint(),
                        f.data.solution()));
                default -> { } // the spawn is written separately
            }
        }
        Pos spawnPos = spawn.data.add(dx, dy, dz);
        // Drop texts, hazards and safe entries nothing refers to any more.
        Map<String, String> usedTexts = new LinkedHashMap<>();
        texts.forEach((key, text) -> {
            if (labels.stream().anyMatch(label -> label.text().equals(key)) || !key.startsWith(TEXT_PREFIX)) {
                usedTexts.put(key, text);
            }
        });
        return new MapDefinition(mapId, name, newWidth, newDepth, blocks, spawnPos, objects, labels, figures, cards,
                marks, fires, usedTexts, new LinkedHashMap<>(hazards), new LinkedHashMap<>(safe));
    }

    /** Prefix of text keys the editor makes up; those are dropped on export once no label uses them. */
    static final String TEXT_PREFIX = "text_";

    private static boolean kept(Block block) {
        return !block.air() && !block.compare(Block.BARRIER);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Elements

    /** One editable part of the map. Coordinates in {@code data} are local. */
    abstract class Element {

        final List<Entity> entities = new ArrayList<>();
        Entity handle;

        abstract void show();

        abstract String describe();

        /** Local point used for the export bounds and to put things on top. */
        abstract Point anchor();

        /** Moves by a local offset; block-based elements round to whole blocks. */
        abstract void move(double x, double y, double z);

        /** Turns by degrees; false when the element has no direction. */
        boolean rotate(float degrees) {
            return false;
        }

        boolean blockBased() {
            return false;
        }

        void hide() {
            for (Entity entity : entities) {
                builder.forgetCard(entity);
                if (entity.getTag(Tags.FURNITURE_ID) != null) {
                    builder.furniture().remove(entity); // also removes the model and its barrier blocks
                } else {
                    entity.remove();
                }
            }
            entities.clear();
            handles.values().removeIf(element -> element == this);
            handle = null;
        }

        void refresh() {
            boolean wasSelected = selected == this;
            hide();
            show();
            if (wasSelected) {
                highlight(true);
            }
        }

        void highlight(boolean on) {
            for (Entity entity : entities) {
                entity.setGlowing(on);
            }
            if (handle != null) {
                builder.furniture().model(handle).ifPresent(model -> model.setGlowing(on));
            }
        }

        void setHandle(Entity entity) {
            handle = entity;
            handles.put(entity, this);
            if (!entities.contains(entity)) {
                entities.add(entity);
            }
        }

        /** A clickable box for elements that have none of their own. */
        Entity newHandle(Point local, float width, float height) {
            Entity box = new Entity(EntityType.INTERACTION);
            box.setNoGravity(true);
            box.editEntityMeta(InteractionMeta.class, meta -> {
                meta.setWidth(width);
                meta.setHeight(height);
                meta.setResponse(true);
            });
            box.setInstance(instance, local.add(ORIGIN));
            return box;
        }

        /** A text that always faces the viewer, used for the editor-only markers. */
        Entity tag(Point local, Component text) {
            Entity display = new Entity(EntityType.TEXT_DISPLAY);
            display.setNoGravity(true);
            display.editEntityMeta(TextDisplayMeta.class, meta -> {
                meta.setText(text);
                meta.setBillboardRenderConstraints(AbstractDisplayMeta.BillboardConstraints.CENTER);
                meta.setBackgroundColor(0xA0000000);
                meta.setScale(new Vec(0.6, 0.6, 0.6));
                meta.setSeeThrough(true);
            });
            display.setInstance(instance, local.add(ORIGIN));
            entities.add(display);
            return display;
        }
    }

    final class ObjectElement extends Element {

        PlacedObject data;

        ObjectElement(PlacedObject data) {
            this.data = data;
        }

        @Override
        void show() {
            builder.placeObject(instance, mapDefinitionStub(), ORIGIN, data).ifPresent(this::setHandle);
            if (data.hazard() != null || data.safe() != null || data.give()) {
                String text = data.hazard() != null ? "⚠ " + data.hazard() : data.safe() != null ? "✔ " + data.safe() : "✋ nehmen";
                tag(anchor().add(0, 1.2, 0), Component.text(text, data.hazard() != null ? NamedTextColor.RED
                        : data.safe() != null ? NamedTextColor.GREEN : NamedTextColor.AQUA));
            }
        }

        @Override
        String describe() {
            return data.id();
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        void move(double x, double y, double z) {
            data = data.at(data.x() + x, data.y() + y, data.z() + z, data.yaw());
            refresh();
        }

        @Override
        boolean rotate(float degrees) {
            data = data.at(data.x(), data.y(), data.z(), normalize(data.yaw() + degrees));
            refresh();
            return true;
        }

        void update(PlacedObject next) {
            data = next;
            refresh();
        }
    }

    final class LabelElement extends Element {

        Label data;

        LabelElement(Label data) {
            this.data = data;
        }

        @Override
        void show() {
            entities.add(builder.placeLabel(instance, mapDefinitionStub(), ORIGIN, data));
            setHandle(newHandle(anchor(), 0.6f, 0.4f));
        }

        @Override
        String describe() {
            return "Text " + data.text();
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        void move(double x, double y, double z) {
            data = new Label(data.text(), data.x() + x, data.y() + y, data.z() + z, data.yaw());
            refresh();
        }

        @Override
        boolean rotate(float degrees) {
            data = new Label(data.text(), data.x(), data.y(), data.z(), normalize(data.yaw() + degrees));
            refresh();
            return true;
        }
    }

    final class FigureElement extends Element {

        Figure data;

        FigureElement(Figure data) {
            this.data = data;
        }

        @Override
        void show() {
            entities.add(builder.placeFigure(instance, mapId, ORIGIN, data));
            setHandle(newHandle(anchor(), 0.7f, 1.9f));
        }

        @Override
        String describe() {
            return "Figur " + data.name();
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        void move(double x, double y, double z) {
            data = new Figure(data.name(), data.x() + x, data.y() + y, data.z() + z, data.yaw());
            refresh();
        }

        @Override
        boolean rotate(float degrees) {
            data = new Figure(data.name(), data.x(), data.y(), data.z(), normalize(data.yaw() + degrees));
            refresh();
            return true;
        }
    }

    final class CardElement extends Element {

        MissionCard data;

        CardElement(MissionCard data) {
            this.data = data;
        }

        @Override
        void show() {
            List<Entity> placed = builder.placeCard(instance, mapId, ORIGIN, data);
            entities.addAll(placed);
            setHandle(placed.isEmpty() ? newHandle(anchor(), 1f, 1f) : placed.getLast());
            tag(anchor().add(0.5, 1.9, 0.5), Component.text("Missionskarte: " + data.mission(), NamedTextColor.GOLD));
        }

        @Override
        String describe() {
            return "Missionskarte " + data.mission();
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        boolean blockBased() {
            return true;
        }

        @Override
        void move(double x, double y, double z) {
            data = new MissionCard(data.mission(), data.x() + (int) Math.signum(x), data.y() + (int) Math.signum(y),
                    data.z() + (int) Math.signum(z));
            refresh();
        }
    }

    final class MarkElement extends Element {

        BlockMark data;

        MarkElement(BlockMark data) {
            this.data = data;
        }

        @Override
        void show() {
            setHandle(builder.placeMark(instance, mapId, ORIGIN, data));
            String text = data.hazard() != null ? "⚠ " + data.hazard() : data.safe() != null ? "✔ " + data.safe()
                    : "⚙ " + data.action();
            tag(anchor().add(0.5, 1.3, 0.5), Component.text(text, data.hazard() != null ? NamedTextColor.RED
                    : data.safe() != null ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
        }

        @Override
        String describe() {
            return "Markierter Block";
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        boolean blockBased() {
            return true;
        }

        @Override
        void move(double x, double y, double z) {
            data = new BlockMark(data.x() + (int) Math.signum(x), data.y() + (int) Math.signum(y),
                    data.z() + (int) Math.signum(z), data.hazard(), data.safe(), data.action());
            refresh();
        }

        void update(BlockMark next) {
            data = next;
            refresh();
        }
    }

    final class FireElement extends Element {

        FireSpot data;

        FireElement(FireSpot data) {
            this.data = data;
        }

        @Override
        void show() {
            tag(anchor().add(0.5, 0.5, 0.5), Component.text("🔥 " + data.order() + " · Klasse "
                    + data.fireClass().toUpperCase() + (data.solution() != null ? " · " + data.solution() : "")
                    + "\n" + data.title(), NamedTextColor.GOLD));
            setHandle(newHandle(anchor().add(0.5, 0, 0.5), 0.8f, 0.8f));
        }

        @Override
        String describe() {
            return "Feuerstelle " + data.order();
        }

        @Override
        Point anchor() {
            return new Pos(data.x(), data.y(), data.z());
        }

        @Override
        boolean blockBased() {
            return true;
        }

        @Override
        void move(double x, double y, double z) {
            data = new FireSpot(data.x() + (int) Math.signum(x), data.y() + (int) Math.signum(y),
                    data.z() + (int) Math.signum(z), data.fireClass(), data.order(), data.title(), data.hint(),
                    data.solution());
            refresh();
        }

        void update(FireSpot next) {
            data = next;
            refresh();
        }
    }

    final class SpawnElement extends Element {

        Pos data;

        SpawnElement(Pos data) {
            this.data = data;
        }

        @Override
        void show() {
            tag(new Pos(data.x(), data.y() + 0.6, data.z()), Component.text("⚑ Spawn "
                    + BlockStates.horizontal(data.yaw()).name().toLowerCase(), NamedTextColor.AQUA));
            setHandle(newHandle(anchor(), 0.6f, 0.6f));
        }

        @Override
        String describe() {
            return "Spawn";
        }

        @Override
        Point anchor() {
            return data;
        }

        @Override
        void move(double x, double y, double z) {
            data = data.add(x, y, z);
            refresh();
        }

        @Override
        boolean rotate(float degrees) {
            data = data.withYaw(normalize(data.yaw() + degrees));
            refresh();
            return true;
        }

        void set(Pos position) {
            data = position;
            refresh();
        }
    }

    SpawnElement spawn() {
        return spawn;
    }

    /** The builder needs a map for ids, texts and warnings; this view reflects the current editor state. */
    MapDefinition mapDefinitionStub() {
        return new MapDefinition(mapId, name, width, depth, new Block[0][][], Pos.ZERO, List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), texts, hazards, safe);
    }

    static float normalize(float yaw) {
        float value = ((yaw % 360) + 360) % 360;
        return value > 180 ? value - 360 : value;
    }
}
