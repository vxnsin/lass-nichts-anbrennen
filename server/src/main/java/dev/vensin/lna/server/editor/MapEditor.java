package dev.vensin.lna.server.editor;

import dev.vensin.lna.server.Tags;
import dev.vensin.lna.server.command.Operators;
import dev.vensin.lna.server.editor.EditSession.CardElement;
import dev.vensin.lna.server.editor.EditSession.Element;
import dev.vensin.lna.server.editor.EditSession.FigureElement;
import dev.vensin.lna.server.editor.EditSession.FireElement;
import dev.vensin.lna.server.editor.EditSession.LabelElement;
import dev.vensin.lna.server.editor.EditSession.MarkElement;
import dev.vensin.lna.server.editor.EditSession.ObjectElement;
import dev.vensin.lna.server.editor.EditSession.Prompt;
import dev.vensin.lna.server.furniture.Furniture;
import dev.vensin.lna.server.furniture.Mount;
import dev.vensin.lna.server.item.CustomItem;
import dev.vensin.lna.server.item.Items;
import dev.vensin.lna.server.map.MapBuilder;
import dev.vensin.lna.server.map.MapDefinition;
import dev.vensin.lna.server.map.MapDefinition.BlockMark;
import dev.vensin.lna.server.map.MapDefinition.Figure;
import dev.vensin.lna.server.map.MapDefinition.FireSpot;
import dev.vensin.lna.server.map.MapDefinition.Hazard;
import dev.vensin.lna.server.map.MapDefinition.Label;
import dev.vensin.lna.server.map.MapDefinition.MissionCard;
import dev.vensin.lna.server.map.MapDefinition.PlacedObject;
import dev.vensin.lna.server.map.MapWriter;
import dev.vensin.lna.server.mission.MissionInfo;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.minestom.server.MinecraftServer;
import net.minestom.server.command.CommandManager;
import net.minestom.server.command.builder.Command;
import net.minestom.server.command.builder.arguments.ArgumentType;
import net.minestom.server.command.builder.arguments.ArgumentWord;
import net.minestom.server.command.builder.arguments.number.ArgumentInteger;
import net.minestom.server.command.builder.suggestion.SuggestionEntry;
import net.minestom.server.coordinate.BlockVec;
import net.minestom.server.coordinate.Point;
import net.minestom.server.coordinate.Pos;
import net.minestom.server.coordinate.Vec;
import net.minestom.server.entity.Entity;
import net.minestom.server.entity.GameMode;
import net.minestom.server.entity.Player;
import net.minestom.server.entity.PlayerHand;
import net.minestom.server.event.GlobalEventHandler;
import net.minestom.server.event.inventory.InventoryPreClickEvent;
import net.minestom.server.event.player.PlayerBlockInteractEvent;
import net.minestom.server.event.player.PlayerBlockPlaceEvent;
import net.minestom.server.event.player.PlayerChatEvent;
import net.minestom.server.event.player.PlayerDisconnectEvent;
import net.minestom.server.event.player.PlayerEntityInteractEvent;
import net.minestom.server.event.player.PlayerUseItemEvent;
import net.minestom.server.instance.Instance;
import net.minestom.server.instance.InstanceContainer;
import net.minestom.server.instance.LightingChunk;
import net.minestom.server.instance.block.Block;
import net.minestom.server.instance.block.BlockFace;
import net.minestom.server.item.ItemStack;
import net.minestom.server.item.Material;
import net.minestom.server.utils.Direction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code /setup-dev}: build and furnish maps in game, then export them as a map file. Every editing player gets a
 * private copy of the map in creative mode, tools in the hotbar and a menu with all items and mission markers.
 */
public final class MapEditor {

    private static final Logger LOG = LoggerFactory.getLogger(MapEditor.class);
    private static final Path EXPORT_DIRECTORY = Path.of("export");
    private static final double FINE_STEP = 1 / 16.0;
    private static final double COARSE_STEP = 0.5;
    /** Right-clicking a block or entity is followed by a use-item packet; ignore that echo. */
    private static final long ECHO_MILLIS = 150;

    private static final String MENU = "menu";
    private static final String SELECT = "select";
    private static final String ROTATE = "rotate";
    private static final String MOVE = "move";
    private static final String PROPERTIES = "properties";
    private static final String REMOVE = "remove";
    private static final String PLACE = "place";
    private static final String SPAWN = "marker:spawn";
    private static final String FIRE = "marker:fire";
    private static final String TEXT = "marker:text";
    private static final String CARD = "marker:card";
    private static final String FIGURE = "marker:figure";

    private enum Tab { FURNITURE, SIGNS, ITEMS, MARKERS }

    private final MapBuilder builder;
    private final Items items;
    private final Map<String, MapDefinition> maps;
    private final Map<String, MissionInfo> missions;
    private final ModelShapes shapes;
    private final Operators operators;
    private final Instance world;
    private final Supplier<Pos> hubSpawn;
    private final Map<UUID, EditSession> sessions = new HashMap<>();
    private final Map<UUID, Long> lastHandled = new HashMap<>();

    public MapEditor(MapBuilder builder, Items items, Map<String, MapDefinition> maps, Map<String, MissionInfo> missions,
                     byte[] pack, Operators operators, Instance world, Supplier<Pos> hubSpawn) throws IOException {
        this.builder = builder;
        this.items = items;
        this.maps = maps;
        this.missions = missions;
        this.shapes = ModelShapes.read(pack, items.all());
        this.operators = operators;
        this.world = world;
        this.hubSpawn = hubSpawn;
    }

    public boolean isEditing(Player player) {
        return sessions.containsKey(player.getUuid());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Command

    public void register(CommandManager commands, GlobalEventHandler events) {
        ArgumentWord mapId = ArgumentType.Word("map");
        mapId.setSuggestionCallback((sender, context, suggestion) ->
                maps.keySet().forEach(id -> suggestion.addEntry(new SuggestionEntry(id))));
        ArgumentWord newId = ArgumentType.Word("id");
        ArgumentInteger width = ArgumentType.Integer("breite");
        ArgumentInteger depth = ArgumentType.Integer("tiefe");

        Command command = new Command("setup-dev");
        command.setCondition((sender, input) -> operators.allows(sender));
        command.setDefaultExecutor((sender, context) -> {
            if (sender instanceof Player player) {
                EditSession session = sessions.get(player.getUuid());
                if (session == null) {
                    openMapChooser(player);
                } else {
                    openMainMenu(session, Tab.FURNITURE, 0);
                }
            }
        });
        command.addSyntax((sender, context) -> {
            if (sender instanceof Player player) {
                MapDefinition map = maps.get(context.get(mapId));
                if (map == null) {
                    say(player, "<red>Unbekannte Map: " + context.get(mapId) + "</red>");
                } else {
                    start(player, map);
                }
            }
        }, mapId);
        Command create = new Command("neu");
        create.addSyntax((sender, context) -> createMap(sender, context.get(newId), 20, 20), newId);
        create.addSyntax((sender, context) -> createMap(sender, context.get(newId), context.get(width),
                context.get(depth)), newId, width, depth);
        Command export = new Command("export");
        export.setDefaultExecutor((sender, context) -> session(sender).ifPresent(this::export));
        Command leave = new Command("verlassen");
        leave.setDefaultExecutor((sender, context) -> session(sender).ifPresent(this::leave));
        command.addSubcommands(create, export, leave);
        commands.register(command);

        events.addListener(PlayerBlockInteractEvent.class, this::onBlockInteract);
        events.addListener(PlayerEntityInteractEvent.class, this::onEntityInteract);
        events.addListener(PlayerUseItemEvent.class, this::onUseItem);
        events.addListener(PlayerBlockPlaceEvent.class, this::onBlockPlace);
        events.addListener(PlayerChatEvent.class, this::onChat);
        events.addListener(InventoryPreClickEvent.class, event -> {
            if (event.getInventory() instanceof Menu menu) {
                event.setCancelled(true);
                menu.click(event.getSlot());
            }
        });
        events.addListener(PlayerDisconnectEvent.class, event -> {
            EditSession session = sessions.remove(event.getPlayer().getUuid());
            if (session != null) {
                session.close();
                MinecraftServer.getSchedulerManager().scheduleNextTick(() ->
                        MinecraftServer.getInstanceManager().unregisterInstance(session.instance));
            }
        });
    }

    private Optional<EditSession> session(Object sender) {
        if (sender instanceof Player player) {
            EditSession session = sessions.get(player.getUuid());
            if (session == null) {
                say(player, "<gray>Du bearbeitest gerade keine Map. Starte mit /setup-dev.</gray>");
            }
            return Optional.ofNullable(session);
        }
        return Optional.empty();
    }

    private void createMap(Object sender, String id, int width, int depth) {
        if (!(sender instanceof Player player)) {
            return;
        }
        if (!id.matches("[a-z0-9_]+")) {
            say(player, "<red>Die Map-ID darf nur Kleinbuchstaben, Ziffern und _ enthalten.</red>");
            return;
        }
        if (maps.containsKey(id)) {
            say(player, "<red>Die Map " + id + " gibt es schon. Bearbeite sie mit /setup-dev " + id + ".</red>");
            return;
        }
        int w = Math.clamp(width, 4, 96);
        int d = Math.clamp(depth, 4, 96);
        Block[][][] blocks = new Block[1][d][w];
        for (Block[] row : blocks[0]) {
            java.util.Arrays.fill(row, Block.SMOOTH_STONE);
        }
        start(player, new MapDefinition(id, id, w, d, blocks, new Pos(w / 2.0, 1, d / 2.0), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), Map.of(), Map.of(), Map.of()));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Session start and end

    private void start(Player player, MapDefinition map) {
        if (sessions.containsKey(player.getUuid())) {
            say(player, "<red>Du bearbeitest schon eine Map. Erst exportieren oder /setup-dev verlassen.</red>");
            return;
        }
        InstanceContainer instance = MinecraftServer.getInstanceManager().createInstanceContainer();
        instance.setChunkSupplier(LightingChunk::new);
        instance.defaultClock().time(6000);
        instance.defaultClock().pause();
        instance.setTag(Tags.EDITOR, true);
        EditSession session = new EditSession(player, map, instance, builder);
        sessions.put(player.getUuid(), session);
        player.setInstance(instance, session.spawnPosition()).thenRun(() -> {
            player.setGameMode(GameMode.CREATIVE);
            player.setAllowFlying(true);
            giveTools(player);
            say(player, "<gold><bold>Editor:</bold></gold> <white>" + map.name() + "</white> <gray>(" + map.id() + ")</gray>");
            say(player, "<gray>Baue mit normalen Blöcken (E = alle Blöcke). Buch = Menü mit Möbeln, Schildern, "
                    + "Gegenständen und Missions-Markern; dort schaltet „Bau-Modus“ die Hotbar frei. "
                    + "Fertig? Menü → Exportieren.</gray>");
        });
    }

    private void leave(EditSession session) {
        Player player = session.player;
        sessions.remove(player.getUuid());
        session.close();
        player.closeInventory();
        player.getInventory().clear();
        player.setInstance(world, hubSpawn.get()).thenRun(() -> {
            player.setGameMode(GameMode.ADVENTURE);
            player.setAllowFlying(false);
            MinecraftServer.getInstanceManager().unregisterInstance(session.instance);
        });
        say(player, "<gray>Editor verlassen. Nicht exportierte Änderungen sind weg.</gray>");
    }

    private void export(EditSession session) {
        try {
            MapDefinition map = session.export();
            String yaml = MapWriter.write(map);
            Files.createDirectories(EXPORT_DIRECTORY);
            Path file = EXPORT_DIRECTORY.resolve(session.mapId + ".yml");
            Files.writeString(file, yaml, StandardCharsets.UTF_8);
            say(session.player, "<green>Exportiert:</green> <white>" + file + "</white> <gray>(" + map.width() + "×"
                    + map.depth() + ", " + map.layers() + " Ebenen, " + map.objects().size() + " Objekte, "
                    + map.fires().size() + " Feuerstellen)</gray>");
            LOG.info("{} exported map {} to {}", session.player.getUsername(), session.mapId, file.toAbsolutePath());
        } catch (IOException | RuntimeException e) {
            say(session.player, "<red>Export fehlgeschlagen: " + e.getMessage() + "</red>");
            LOG.error("Export of {} failed", session.mapId, e);
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Tools

    private void giveTools(Player player) {
        player.getInventory().clear();
        player.getInventory().setItemStack(0, tool(Material.BOOK, MENU, "<gold>Menü</gold>",
                "<gray>Rechtsklick: Möbel, Schilder, Gegenstände,</gray>", "<gray>Missions-Marker, Export</gray>"));
        player.getInventory().setItemStack(1, tool(Material.BLAZE_ROD, SELECT, "<yellow>Auswählen</yellow>",
                "<gray>Rechtsklick auf etwas: auswählen</gray>", "<gray>Rechtsklick in die Luft: abwählen</gray>"));
        player.getInventory().setItemStack(2, tool(Material.CLOCK, ROTATE, "<yellow>Drehen</yellow>",
                "<gray>Rechtsklick: Auswahl um 90° drehen</gray>", "<gray>Schleichen: um 15°</gray>"));
        player.getInventory().setItemStack(3, tool(Material.LEAD, MOVE, "<yellow>Verschieben</yellow>",
                "<gray>Rechtsklick: Auswahl 1/16 Block in Blickrichtung</gray>",
                "<gray>Schleichen: einen halben Block</gray>", "<gray>Steil nach oben/unten schauen: Höhe</gray>"));
        player.getInventory().setItemStack(4, tool(Material.NAME_TAG, PROPERTIES, "<yellow>Eigenschaften</yellow>",
                "<gray>Rechtsklick auf ein Objekt oder einen Marker:</gray>",
                "<gray>Gefahr, Fehlalarm, Brandklasse, Text …</gray>",
                "<gray>Rechtsklick auf einen Block: Block markieren</gray>"));
        player.getInventory().setItemStack(5, tool(Material.SHEARS, REMOVE, "<red>Entfernen</red>",
                "<gray>Rechtsklick auf ein Objekt oder einen Marker</gray>"));
        player.setHeldItemSlot((byte) 0);
    }

    /** Slots in the upper inventory where the tools wait while building. */
    private static final int STORAGE = 27;

    /** Swaps tools 1–5 between the hotbar and the upper inventory; the menu book always stays in slot 0. */
    private static boolean toggleBuildMode(Player player) {
        boolean toolsInHotbar = SELECT.equals(player.getInventory().getItemStack(1).getTag(Tags.EDITOR_TOOL));
        for (int i = 1; i <= 5; i++) {
            ItemStack hotbar = player.getInventory().getItemStack(i);
            ItemStack stored = player.getInventory().getItemStack(STORAGE + i);
            player.getInventory().setItemStack(i, stored);
            player.getInventory().setItemStack(STORAGE + i, hotbar);
        }
        return toolsInHotbar;
    }

    private static ItemStack tool(Material material, String id, String name, String... lore) {
        return Menu.icon(material, name, lore).withTag(Tags.EDITOR_TOOL, id);
    }

    /** Puts an item into the first free slot from 6 on (or slot 8) and selects it. */
    private static void hand(Player player, ItemStack stack) {
        int slot = 8;
        for (int i = 6; i <= 8; i++) {
            if (player.getInventory().getItemStack(i).isAir()) {
                slot = i;
                break;
            }
        }
        player.getInventory().setItemStack(slot, stack);
        player.setHeldItemSlot((byte) slot);
    }

    private ItemStack placeItem(CustomItem item) {
        return items.create(item).withTag(Tags.EDITOR_TOOL, PLACE).withTag(Tags.EDITOR_PLACE, item.id());
    }

    // ---------------------------------------------------------------------------------------------------------
    // Events

    private void onBlockInteract(PlayerBlockInteractEvent event) {
        EditSession session = sessions.get(event.getPlayer().getUuid());
        if (session == null || event.getHand() != PlayerHand.MAIN) {
            return;
        }
        ItemStack held = event.getPlayer().getItemInMainHand();
        String tool = held.getTag(Tags.EDITOR_TOOL);
        if (tool == null) {
            return; // building with blocks, opening doors: normal behaviour
        }
        event.setCancelled(true);
        event.setBlockingItemUse(true);
        handled(event.getPlayer());
        Point cursor = relative(event.getCursorPosition(), event.getBlockPosition());
        onBlock(session, tool, held, event.getBlockPosition(), event.getBlock(), event.getBlockFace(), cursor);
    }

    private void onEntityInteract(PlayerEntityInteractEvent event) {
        EditSession session = sessions.get(event.getPlayer().getUuid());
        if (session == null || event.getHand() != PlayerHand.MAIN) {
            return;
        }
        Optional<Element> element = session.byHandle(event.getTarget());
        if (element.isEmpty()) {
            return;
        }
        ItemStack held = event.getPlayer().getItemInMainHand();
        String tool = held.getTag(Tags.EDITOR_TOOL);
        if (tool == null) {
            return;
        }
        handled(event.getPlayer());
        onElement(session, tool, held, element.get(), event.getInteractPosition());
    }

    private void onUseItem(PlayerUseItemEvent event) {
        EditSession session = sessions.get(event.getPlayer().getUuid());
        if (session == null || event.getHand() != PlayerHand.MAIN) {
            return;
        }
        String tool = event.getItemStack().getTag(Tags.EDITOR_TOOL);
        if (tool == null || recentlyHandled(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        Player player = session.player;
        switch (tool) {
            case MENU -> openMainMenu(session, Tab.FURNITURE, 0);
            case SELECT -> {
                session.select(null);
                player.sendActionBar(text("<gray>Nichts ausgewählt</gray>"));
            }
            case ROTATE -> rotateSelected(session);
            case MOVE -> moveSelected(session);
            default -> player.sendActionBar(text("<gray>Auf einen Block oder ein Objekt klicken</gray>"));
        }
    }

    private void onBlockPlace(PlayerBlockPlaceEvent event) {
        if (!Boolean.TRUE.equals(event.getInstance().getTag(Tags.EDITOR))) {
            return;
        }
        Block block = BlockStates.forPlacement(event.getBlock(), event.getBlockFace(),
                relative(event.getCursorPosition(), event.getBlockPosition().relative(event.getBlockFace().getOppositeFace())),
                event.getPlayer().getPosition());
        event.setBlock(block);
        if (BlockStates.twoTall(block)) {
            BlockVec above = event.getBlockPosition().add(0, 1, 0);
            if (event.getInstance().getBlock(above).air()) {
                MinecraftServer.getSchedulerManager().scheduleNextTick(() ->
                        event.getInstance().setBlock(above, block.withProperty("half", "upper")));
            }
        }
    }

    private void onChat(PlayerChatEvent event) {
        EditSession session = sessions.get(event.getPlayer().getUuid());
        if (session == null || session.prompt == null) {
            return;
        }
        event.setCancelled(true);
        Prompt prompt = session.prompt;
        session.prompt = null;
        String answer = event.getRawMessage().trim();
        MinecraftServer.getSchedulerManager().scheduleNextTick(() -> {
            if (answer.equalsIgnoreCase("abbrechen")) {
                say(session.player, "<gray>Abgebrochen.</gray>");
            } else {
                prompt.answer().accept(answer);
            }
        });
    }

    private void ask(EditSession session, String question, Consumer<String> answer) {
        session.player.closeInventory();
        session.prompt = new Prompt(question, answer);
        say(session.player, "<gold>›</gold> <white>" + question + "</white> <gray>(in den Chat schreiben, "
                + "„abbrechen“ zum Abbrechen)</gray>");
    }

    // ---------------------------------------------------------------------------------------------------------
    // Using tools on blocks

    private void onBlock(EditSession session, String tool, ItemStack held, BlockVec position, Block block,
                         BlockFace face, Point cursor) {
        Player player = session.player;
        Pos local = EditSession.local(position);
        int bx = local.blockX();
        int by = local.blockY();
        int bz = local.blockZ();
        double top = top(block);
        switch (tool) {
            case PLACE -> {
                String id = held.getTag(Tags.EDITOR_PLACE);
                items.get(id).ifPresent(item -> placeOnBlock(session, item, local, block, face, cursor));
            }
            case SELECT -> {
                session.select(null);
                player.sendActionBar(text("<gray>Nichts ausgewählt</gray>"));
            }
            case ROTATE -> rotateSelected(session);
            case MOVE -> moveSelected(session);
            case PROPERTIES -> {
                Optional<Element> existing = elementAtBlock(session, bx, by, bz);
                if (existing.isPresent()) {
                    openProperties(session, existing.get());
                } else {
                    openBlockMarkMenu(session, null, new BlockMark(bx, by, bz, null, null, null));
                }
            }
            case REMOVE -> elementAtBlock(session, bx, by, bz).ifPresentOrElse(element -> remove(session, element),
                    () -> player.sendActionBar(text("<gray>Hier ist nichts zum Entfernen. Blöcke baust du normal ab.</gray>")));
            case SPAWN -> {
                if (face != BlockFace.TOP) {
                    player.sendActionBar(text("<red>Klicke auf die Oberseite eines Blocks.</red>"));
                    return;
                }
                session.spawn().set(new Pos(bx + 0.5, by + top, bz + 0.5, snap(player.getPosition().yaw(), 90), 0));
                say(player, "<green>Spawn gesetzt.</green> <gray>Blickrichtung wie deine jetzige.</gray>");
            }
            case FIRE -> createFire(session, bx, (int) Math.floor(by + top + 0.5), bz);
            case TEXT -> {
                Pos at = face == BlockFace.TOP
                        ? new Pos(bx + snap(cursor.x()), by + top + 0.6, bz + snap(cursor.z()), facePlayer(player), 0)
                        : textOnFace(face, bx, by, bz, cursor);
                if (face == BlockFace.BOTTOM) {
                    player.sendActionBar(text("<red>Klicke auf eine Wand oder die Oberseite eines Blocks.</red>"));
                    return;
                }
                createLabel(session, at);
            }
            case CARD -> openMissionChooser(session, mission -> {
                session.add(session.new CardElement(new MissionCard(mission, bx, by, bz)));
                say(player, "<green>Missionskarte gesetzt.</green>");
            });
            case FIGURE -> {
                if (face != BlockFace.TOP) {
                    player.sendActionBar(text("<red>Klicke auf die Oberseite eines Blocks.</red>"));
                    return;
                }
                ask(session, "Welcher Spielername (für den Skin)?", name -> {
                    session.add(session.new FigureElement(new Figure(name, bx + 0.5, by + top, bz + 0.5, facePlayer(player))));
                    say(player, "<green>Figur gesetzt.</green> <gray>Text darüber: Marker „Text“.</gray>");
                });
            }
            default -> { }
        }
    }

    private void placeOnBlock(EditSession session, CustomItem item, Pos local, Block block, BlockFace face, Point cursor) {
        Player player = session.player;
        boolean prop = isProp(item);
        Mount mount = prop ? Mount.FLOOR : builder.furniture().placementOf(item, false).mount();
        int bx = local.blockX();
        int by = local.blockY();
        int bz = local.blockZ();
        boolean fine = player.isSneaking();
        PlacedObject object;
        switch (mount) {
            case WALL -> {
                if (face == BlockFace.TOP || face == BlockFace.BOTTOM) {
                    player.sendActionBar(text("<red>Das hängt an der Wand: klicke auf eine Wandseite.</red>"));
                    return;
                }
                Direction out = face.toDirection();
                double y = fine ? by + snap(cursor.y()) - 0.5 : by;
                object = new PlacedObject(item.id(), bx + out.normalX() + 0.5, y, bz + out.normalZ() + 0.5,
                        yaw(out), prop, null, null, null, false);
            }
            case CEILING -> {
                if (face != BlockFace.BOTTOM) {
                    player.sendActionBar(text("<red>Das hängt an der Decke: klicke von unten an die Decke.</red>"));
                    return;
                }
                object = new PlacedObject(item.id(), bx + 0.5, by - 1, bz + 0.5, facePlayer(player), prop, null,
                        null, null, false);
            }
            default -> {
                if (face == BlockFace.TOP) {
                    double x = fine ? bx + snap(cursor.x()) : bx + 0.5;
                    double z = fine ? bz + snap(cursor.z()) : bz + 0.5;
                    object = new PlacedObject(item.id(), x, by + top(block), z, facePlayer(player), prop, null,
                            null, null, false);
                } else if (face == BlockFace.BOTTOM) {
                    player.sendActionBar(text("<red>Klicke auf den Boden oder an eine Wand.</red>"));
                    return;
                } else {
                    // Clicked a wall: stand on the floor in front of it, back to the wall.
                    Direction out = face.toDirection();
                    int cx = bx + out.normalX();
                    int cz = bz + out.normalZ();
                    double floor = floorBelow(session, cx, by, cz);
                    object = new PlacedObject(item.id(), cx + 0.5, floor, cz + 0.5, yaw(out), prop, null, null,
                            null, false);
                }
            }
        }
        ObjectElement element = session.new ObjectElement(object);
        session.add(element);
        session.select(element);
        player.sendActionBar(text("<green>" + item.id() + " gesetzt</green> <gray>· ausgewählt, Drehen/Verschieben"
                + " wirken darauf</gray>"));
    }

    /** Top of the highest block at or below y in that column (local), as the height something stands at. */
    private static double floorBelow(EditSession session, int x, int y, int z) {
        for (int cy = y; cy > y - 12; cy--) {
            Block block = session.instance.getBlock(EditSession.ORIGIN.blockX() + x, EditSession.ORIGIN.blockY() + cy,
                    EditSession.ORIGIN.blockZ() + z);
            if (!block.air() && !block.compare(Block.BARRIER) && block.collisionShape().relativeEnd().y() > 0) {
                return cy + top(block);
            }
        }
        return y;
    }

    private Optional<Element> elementAtBlock(EditSession session, int x, int y, int z) {
        Predicate<Element> at = element -> element.blockBased() && element.anchor().blockX() == x
                && element.anchor().blockY() == y && element.anchor().blockZ() == z;
        Optional<Element> direct = session.elements.stream().filter(at).findFirst();
        if (direct.isPresent()) {
            return direct;
        }
        // A fire spot sits in the cell above the clicked block.
        return session.elements.stream().filter(element -> element instanceof FireElement && element.anchor().blockX() == x
                && element.anchor().blockY() == y + 1 && element.anchor().blockZ() == z).findFirst();
    }

    // ---------------------------------------------------------------------------------------------------------
    // Using tools on elements

    private void onElement(EditSession session, String tool, ItemStack held, Element element, Point interact) {
        Player player = session.player;
        switch (tool) {
            case SELECT, MOVE -> {
                session.select(element);
                player.sendActionBar(text("<yellow>Ausgewählt:</yellow> <white>" + element.describe() + "</white>"));
            }
            case ROTATE -> {
                session.select(element);
                rotateSelected(session);
            }
            case PROPERTIES -> openProperties(session, element);
            case REMOVE -> remove(session, element);
            case PLACE -> {
                if (!(element instanceof ObjectElement base)) {
                    player.sendActionBar(text("<gray>Darauf kann nichts stehen.</gray>"));
                    return;
                }
                items.get(held.getTag(Tags.EDITOR_PLACE)).ifPresent(item -> {
                    if (hangsOnWall(base)) {
                        // Into a wall holder: same spot and direction, e.g. an extinguisher into its bracket.
                        PlacedObject hung = new PlacedObject(item.id(), base.data.x(), base.data.y(), base.data.z(),
                                base.data.yaw(), isProp(item), null, null, null, false);
                        ObjectElement placed = session.new ObjectElement(hung);
                        session.add(placed);
                        session.select(placed);
                        player.sendActionBar(text("<green>" + item.id() + " in " + base.data.id() + " gehängt</green>"));
                        return;
                    }
                    double x = base.data.x();
                    double z = base.data.z();
                    if (player.isSneaking() && interact != null) {
                        x = snap(base.data.x() + interact.x());
                        z = snap(base.data.z() + interact.z());
                    }
                    PlacedObject object = new PlacedObject(item.id(), x, base.data.y() + shapes.surface(base.data.id()), z,
                            facePlayer(player), isProp(item), null, null, null, false);
                    ObjectElement placed = session.new ObjectElement(object);
                    session.add(placed);
                    session.select(placed);
                    player.sendActionBar(text("<green>" + item.id() + " auf " + base.data.id() + " gestellt</green>"));
                });
            }
            case FIRE -> {
                Point anchor = element.anchor();
                double surface = element instanceof ObjectElement object ? shapes.surface(object.data.id()) : 1;
                createFire(session, anchor.blockX(), (int) Math.floor(anchor.y() + surface + 0.5), anchor.blockZ());
            }
            default -> player.sendActionBar(text("<gray>Mit diesem Werkzeug auf einen Block klicken.</gray>"));
        }
    }

    private boolean hangsOnWall(ObjectElement element) {
        return !element.data.prop() && items.get(element.data.id())
                .map(item -> builder.furniture().placementOf(item, false).mount() == Mount.WALL).orElse(false);
    }

    private void remove(EditSession session, Element element) {
        if (element == session.spawn()) {
            session.player.sendActionBar(text("<red>Den Spawn kann man nur versetzen (Marker „Spawn“).</red>"));
            return;
        }
        session.remove(element);
        session.player.sendActionBar(text("<gray>Entfernt:</gray> <white>" + element.describe() + "</white>"));
    }

    private void rotateSelected(EditSession session) {
        Element selected = session.selected;
        Player player = session.player;
        if (selected == null) {
            player.sendActionBar(text("<gray>Erst etwas auswählen (Lohenstab).</gray>"));
            return;
        }
        float step = player.isSneaking() ? 15 : 90;
        if (selected.rotate(step)) {
            player.sendActionBar(text("<yellow>Gedreht</yellow> <gray>um " + (int) step + "°</gray>"));
        } else {
            player.sendActionBar(text("<gray>" + selected.describe() + " hat keine Richtung.</gray>"));
        }
    }

    private void moveSelected(EditSession session) {
        Element selected = session.selected;
        Player player = session.player;
        if (selected == null) {
            player.sendActionBar(text("<gray>Erst etwas auswählen (Lohenstab).</gray>"));
            return;
        }
        Vec look = player.getPosition().direction();
        double step = selected.blockBased() ? 1 : player.isSneaking() ? COARSE_STEP : FINE_STEP;
        Vec axis;
        if (Math.abs(look.y()) > 0.75) {
            axis = new Vec(0, Math.signum(look.y()), 0);
        } else if (Math.abs(look.x()) > Math.abs(look.z())) {
            axis = new Vec(Math.signum(look.x()), 0, 0);
        } else {
            axis = new Vec(0, 0, Math.signum(look.z()));
        }
        selected.move(axis.x() * step, axis.y() * step, axis.z() * step);
        String direction = axis.y() > 0 ? "hoch" : axis.y() < 0 ? "runter" : axis.x() > 0 ? "nach Osten"
                : axis.x() < 0 ? "nach Westen" : axis.z() > 0 ? "nach Süden" : "nach Norden";
        player.sendActionBar(text("<yellow>Verschoben</yellow> <gray>" + direction + " · "
                + (step == FINE_STEP ? "1/16" : step == COARSE_STEP ? "1/2" : "1") + " Block</gray>"));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Creating mission markers

    private void createFire(EditSession session, int x, int y, int z) {
        openFireClassChooser(session, fireClass -> openSolutionChooser(session, solution ->
                ask(session, "Titel des Brandes (z. B. „Brennender Papierkorb“)?", title ->
                        ask(session, "Hinweis für die Spieler (was hilft?)", hint -> {
                            FireSpot fire = new FireSpot(x, y, z, fireClass, session.nextFireOrder(), title, hint,
                                    solution);
                            session.add(session.new FireElement(fire));
                            say(session.player, "<green>Feuerstelle " + fire.order() + " gesetzt.</green> <gray>"
                                    + "Reihenfolge und Texte änderst du mit Eigenschaften.</gray>");
                        }))));
    }

    private void createLabel(EditSession session, Pos at) {
        ask(session, "Text? Zeilenumbruch mit |, Farben im MiniMessage-Format wie <gold>…</gold>.", text -> {
            String key = EditSession.TEXT_PREFIX + (session.texts.size() + 1);
            while (session.texts.containsKey(key)) {
                key = key + "_";
            }
            session.texts.put(key, lines(text));
            session.add(session.new LabelElement(new Label(key, at.x(), at.y(), at.z(), at.yaw())));
            say(session.player, "<green>Text gesetzt.</green>");
        });
    }

    private static Pos textOnFace(BlockFace face, int bx, int by, int bz, Point cursor) {
        Direction out = face.toDirection();
        double x = bx + (out.normalX() != 0 ? (out.normalX() > 0 ? 1.02 : -0.02) : snap(cursor.x()));
        double z = bz + (out.normalZ() != 0 ? (out.normalZ() > 0 ? 1.02 : -0.02) : snap(cursor.z()));
        double y = by + snap(cursor.y()) - 0.25;
        return new Pos(x, y, z, yaw(out), 0);
    }

    private static String lines(String text) {
        return String.join("\n", text.split("\\s*\\|\\s*"));
    }

    // ---------------------------------------------------------------------------------------------------------
    // Menus

    private void openMapChooser(Player player) {
        Menu menu = new Menu("<gold>Map bearbeiten</gold>");
        int slot = 0;
        for (MapDefinition map : maps.values()) {
            menu.button(slot++, Material.FILLED_MAP, "<white>" + map.name() + "</white>", () -> {
                player.closeInventory();
                start(player, map);
            }, "<gray>" + map.id() + " · " + map.width() + "×" + map.depth() + "</gray>");
        }
        menu.button(Menu.SIZE - 1, Material.LIME_DYE, "<green>Neue Map</green>", () -> {
            player.closeInventory();
            say(player, "<gray>Neue Map: /setup-dev neu <id> [breite] [tiefe]</gray>");
        });
        menu.open(player);
    }

    private void openMainMenu(EditSession session, Tab tab, int page) {
        Menu menu = new Menu("<gold>Editor</gold> <gray>· " + session.name + "</gray>");
        menu.button(0, Material.CRAFTING_TABLE, (tab == Tab.FURNITURE ? "<gold>" : "<white>") + "Möbel & Geräte",
                () -> openMainMenu(session, Tab.FURNITURE, 0));
        menu.button(1, Material.OAK_SIGN, (tab == Tab.SIGNS ? "<gold>" : "<white>") + "Schilder",
                () -> openMainMenu(session, Tab.SIGNS, 0));
        menu.button(2, Material.PAPER, (tab == Tab.ITEMS ? "<gold>" : "<white>") + "Gegenstände",
                () -> openMainMenu(session, Tab.ITEMS, 0), "<gray>Löscher, Gefahren-Objekte, Deko</gray>");
        menu.button(3, Material.BLAZE_POWDER, (tab == Tab.MARKERS ? "<gold>" : "<white>") + "Missions-Marker",
                () -> openMainMenu(session, Tab.MARKERS, 0), "<gray>Spawn, Feuer, Text, Karte, Figur</gray>");
        menu.button(4, Material.BRICKS, "<white>Bau-Modus an/aus</white>", () -> {
            boolean building = toggleBuildMode(session.player);
            session.player.closeInventory();
            say(session.player, building
                    ? "<green>Bau-Modus:</green> <gray>Hotbar-Plätze 2–9 sind frei für Blöcke (E = alle Blöcke). "
                    + "Werkzeuge liegen oben im Inventar, das Buch bleibt vorn.</gray>"
                    : "<green>Werkzeuge sind wieder in der Hotbar.</green> <gray>Blöcke von dort liegen oben im Inventar.</gray>");
        }, "<gray>Legt die Werkzeuge ins Inventar, damit die</gray>", "<gray>Hotbar frei für normale Blöcke ist.</gray>",
                "<gray>Bauen geht auch so: alles, was kein</gray>", "<gray>Werkzeug ist, wird ganz normal gesetzt.</gray>");
        menu.button(5, Material.WRITABLE_BOOK, "<white>Map-Name</white>", () -> ask(session, "Neuer Name der Map?",
                name -> {
                    session.name = name;
                    say(session.player, "<green>Name: " + name + "</green>");
                }), "<gray>" + session.name + "</gray>");
        menu.button(6, Material.REDSTONE_TORCH, "<white>Gefahren-Texte</white>", () -> openHazardList(session),
                "<gray>" + session.hazards.size() + " Gefahren, " + session.safe.size() + " Fehlalarm-Texte</gray>");
        menu.button(7, Material.EMERALD, "<green>Exportieren</green>", () -> {
            session.player.closeInventory();
            export(session);
        }, "<gray>schreibt export/" + session.mapId + ".yml</gray>");
        menu.button(8, Material.OAK_DOOR, "<red>Verlassen</red>", () -> leave(session),
                "<gray>Vorher exportieren!</gray>");

        if (tab == Tab.MARKERS) {
            marker(menu, 9, Material.RECOVERY_COMPASS, SPAWN, "<aqua>Spawn</aqua>", session,
                    "<gray>Oberseite eines Blocks anklicken.</gray>", "<gray>Blickrichtung = deine.</gray>");
            marker(menu, 10, Material.BLAZE_POWDER, FIRE, "<gold>Feuerstelle</gold>", session,
                    "<gray>Für Brand-Missionen (1 und 4).</gray>", "<gray>Block oder Objekt anklicken; das Feuer</gray>",
                    "<gray>brennt darüber. Danach Brandklasse,</gray>", "<gray>Lösung, Titel und Hinweis wählen.</gray>");
            marker(menu, 11, Material.WRITABLE_BOOK, TEXT, "<white>Text</white>", session,
                    "<gray>Wand oder Oberseite anklicken.</gray>");
            marker(menu, 12, Material.FILLED_MAP, CARD, "<gold>Missionskarte</gold>", session,
                    "<gray>Block anklicken (Missionstisch im Hub).</gray>");
            marker(menu, 13, Material.TOTEM_OF_UNDYING, FIGURE, "<white>Figur</white>", session,
                    "<gray>Stehende Figur mit Spieler-Skin.</gray>");
            menu.button(15, Material.NAME_TAG, "<yellow>Gefahr / Fehlalarm an einem Block</yellow>", () -> {
            }, "<gray>Werkzeug „Eigenschaften“ auf den Block.</gray>", "<gray>Für Objekte: Eigenschaften auf das Objekt.</gray>");
        } else {
            List<CustomItem> list = items.all().stream().filter(item -> tabOf(item) == tab)
                    .sorted(Comparator.comparing(CustomItem::id)).toList();
            int perPage = 36;
            int pages = Math.max(1, (list.size() + perPage - 1) / perPage);
            int current = Math.clamp(page, 0, pages - 1);
            for (int i = 0; i < perPage && current * perPage + i < list.size(); i++) {
                CustomItem item = list.get(current * perPage + i);
                menu.button(9 + i, Menu.relabel(items.create(item), item.name(), List.of("<gray>" + item.id() + "</gray>",
                        "<yellow>Klicken: in die Hand nehmen</yellow>")), () -> {
                    hand(session.player, placeItem(item));
                    session.player.closeInventory();
                    session.player.sendActionBar(text("<gray>Rechtsklick auf Boden, Wand oder ein Objekt zum Setzen."
                            + " Schleichen: frei statt Blockmitte.</gray>"));
                });
            }
            if (current > 0) {
                menu.button(45, Material.ARROW, "<white>Zurück</white>", () -> openMainMenu(session, tab, current - 1));
            }
            if (current < pages - 1) {
                menu.button(53, Material.ARROW, "<white>Weiter</white>", () -> openMainMenu(session, tab, current + 1));
            }
        }
        menu.open(session.player);
    }

    private void marker(Menu menu, int slot, Material material, String tool, String name, EditSession session,
                        String... lore) {
        menu.button(slot, material, name, () -> {
            hand(session.player, tool(material, tool, name, lore));
            session.player.closeInventory();
        }, lore);
    }

    private static Tab tabOf(CustomItem item) {
        if (item.hasTag(Furniture.TAG_SIGN)) {
            return Tab.SIGNS;
        }
        return item.hasTag(Furniture.TAG_FURNITURE) ? Tab.FURNITURE : Tab.ITEMS;
    }

    /** Hand-held things become small decoration without collision; furniture and signs keep their own settings. */
    private static boolean isProp(CustomItem item) {
        return tabOf(item) == Tab.ITEMS;
    }

    private void openProperties(EditSession session, Element element) {
        switch (element) {
            case ObjectElement object -> openObjectProperties(session, object);
            case FireElement fire -> openFireProperties(session, fire);
            case LabelElement label -> ask(session, "Neuer Text? (| = neue Zeile)", text -> {
                session.texts.put(label.data.text(), lines(text));
                label.refresh();
                say(session.player, "<green>Text geändert.</green>");
            });
            case FigureElement figure -> ask(session, "Neuer Spielername für den Skin?", name -> {
                Figure data = figure.data;
                session.remove(figure);
                session.add(session.new FigureElement(new Figure(name, data.x(), data.y(), data.z(), data.yaw())));
            });
            case CardElement card -> openMissionChooser(session, mission -> {
                MissionCard data = card.data;
                session.remove(card);
                session.add(session.new CardElement(new MissionCard(mission, data.x(), data.y(), data.z())));
            });
            case MarkElement mark -> openBlockMarkMenu(session, mark, mark.data);
            default -> session.player.sendActionBar(text("<gray>" + element.describe() + " hat keine Eigenschaften.</gray>"));
        }
    }

    private void openObjectProperties(EditSession session, ObjectElement element) {
        PlacedObject data = element.data;
        Menu menu = new Menu("<gold>" + data.id() + "</gold>");
        menu.button(10, Material.REDSTONE_TORCH, "<red>Gefahr</red>", () -> openHazardChooser(session, hazard -> {
            element.update(new PlacedObject(data.id(), data.x(), data.y(), data.z(), data.yaw(), data.prop(),
                    data.collision(), hazard, hazard != null ? null : data.safe(), data.give()));
            openObjectProperties(session, element);
        }), "<gray>Jetzt: " + (data.hazard() == null ? "keine" : data.hazard()) + "</gray>",
                "<gray>Für die Gefahrensuche (Mission 2).</gray>");
        menu.button(11, Material.LIME_DYE, "<green>Fehlalarm-Text</green>", () -> openSafeChooser(session, safe -> {
            element.update(new PlacedObject(data.id(), data.x(), data.y(), data.z(), data.yaw(), data.prop(),
                    data.collision(), safe != null ? null : data.hazard(), safe, data.give()));
            openObjectProperties(session, element);
        }), "<gray>Jetzt: " + (data.safe() == null ? "keiner" : data.safe()) + "</gray>",
                "<gray>Erklärung, wenn jemand das fälschlich meldet.</gray>");
        menu.button(13, Material.CHEST, "<aqua>Zum Nehmen: " + (data.give() ? "ja" : "nein") + "</aqua>", () -> {
            element.update(new PlacedObject(data.id(), data.x(), data.y(), data.z(), data.yaw(), data.prop(),
                    data.collision(), data.hazard(), data.safe(), !data.give()));
            openObjectProperties(session, element);
        }, "<gray>Rechtsklick gibt Spielern das Item,</gray>", "<gray>z. B. Löscher oder Topfdeckel.</gray>");
        menu.button(14, Material.FLOWER_POT, "<white>Deko (klein, ohne Kollision): " + (data.prop() ? "ja" : "nein") + "</white>", () -> {
            element.update(new PlacedObject(data.id(), data.x(), data.y(), data.z(), data.yaw(), !data.prop(),
                    data.collision(), data.hazard(), data.safe(), data.give()));
            openObjectProperties(session, element);
        });
        String collision = data.collision() == null ? "Standard" : data.collision() ? "an" : "aus";
        menu.button(15, Material.IRON_BARS, "<white>Kollision: " + collision + "</white>", () -> {
            Boolean next = data.collision() == null ? Boolean.FALSE : data.collision() ? null : Boolean.TRUE;
            element.update(new PlacedObject(data.id(), data.x(), data.y(), data.z(), data.yaw(), data.prop(), next,
                    data.hazard(), data.safe(), data.give()));
            openObjectProperties(session, element);
        }, "<gray>Standard → aus → an</gray>");
        menu.button(16, Material.BLAZE_POWDER, "<gold>Feuerstelle darüber</gold>", () -> {
            session.player.closeInventory();
            createFire(session, (int) Math.floor(data.x()), (int) Math.floor(data.y() + shapes.surface(data.id()) + 0.5),
                    (int) Math.floor(data.z()));
        });
        menu.button(31, Material.PAPER, "<gray>Position</gray>", () -> { },
                "<gray>x " + MapWriter.number(data.x()) + " · y " + MapWriter.number(data.y())
                        + " · z " + MapWriter.number(data.z()) + " · " + (int) data.yaw() + "°</gray>");
        menu.open(session.player);
    }

    private void openFireProperties(EditSession session, FireElement element) {
        FireSpot data = element.data;
        Menu menu = new Menu("<gold>Feuerstelle " + data.order() + "</gold>");
        menu.button(10, Material.FIRE_CHARGE, "<gold>Brandklasse: " + data.fireClass().toUpperCase() + "</gold>",
                () -> openFireClassChooser(session, fireClass -> {
                    element.update(new FireSpot(data.x(), data.y(), data.z(), fireClass, data.order(), data.title(),
                            data.hint(), data.solution()));
                    openFireProperties(session, element);
                }));
        menu.button(11, Material.LEVER, "<white>Lösung: " + solutionName(data.solution()) + "</white>",
                () -> openSolutionChooser(session, solution -> {
                    element.update(new FireSpot(data.x(), data.y(), data.z(), data.fireClass(), data.order(),
                            data.title(), data.hint(), solution));
                    openFireProperties(session, element);
                }));
        menu.button(12, Material.RED_DYE, "<white>Reihenfolge −</white>", () -> {
            element.update(new FireSpot(data.x(), data.y(), data.z(), data.fireClass(), Math.max(1, data.order() - 1),
                    data.title(), data.hint(), data.solution()));
            openFireProperties(session, element);
        });
        menu.button(13, Material.LIME_DYE, "<white>Reihenfolge +</white>", () -> {
            element.update(new FireSpot(data.x(), data.y(), data.z(), data.fireClass(), data.order() + 1, data.title(),
                    data.hint(), data.solution()));
            openFireProperties(session, element);
        }, "<gray>Jetzt: " + data.order() + "</gray>");
        menu.button(15, Material.NAME_TAG, "<white>Titel</white>", () -> ask(session, "Neuer Titel?", title ->
                element.update(new FireSpot(data.x(), data.y(), data.z(), data.fireClass(), data.order(), title,
                        data.hint(), data.solution()))), "<gray>" + data.title() + "</gray>");
        menu.button(16, Material.BOOK, "<white>Hinweis</white>", () -> ask(session, "Neuer Hinweis?", hint ->
                element.update(new FireSpot(data.x(), data.y(), data.z(), data.fireClass(), data.order(), data.title(),
                        hint, data.solution()))), "<gray>" + data.hint() + "</gray>");
        menu.open(session.player);
    }

    private void openBlockMarkMenu(EditSession session, MarkElement existing, BlockMark data) {
        Menu menu = new Menu("<gold>Block markieren</gold>");
        Consumer<BlockMark> apply = next -> {
            boolean empty = next.hazard() == null && next.safe() == null && next.action() == null;
            if (existing != null && empty) {
                session.remove(existing);
            } else if (existing != null) {
                existing.update(next);
            } else if (!empty) {
                session.add(session.new MarkElement(next));
            }
            session.player.closeInventory();
            say(session.player, empty ? "<gray>Markierung entfernt.</gray>" : "<green>Block markiert.</green>");
        };
        menu.button(10, Material.REDSTONE_TORCH, "<red>Als Gefahr</red>", () -> openHazardChooser(session, hazard ->
                apply.accept(new BlockMark(data.x(), data.y(), data.z(), hazard, null, data.action()))),
                "<gray>z. B. Kisten vor dem Notausgang</gray>");
        menu.button(11, Material.LIME_DYE, "<green>Als Fehlalarm</green>", () -> openSafeChooser(session, safe ->
                apply.accept(new BlockMark(data.x(), data.y(), data.z(), null, safe, data.action()))));
        menu.button(13, Material.LEVER, "<yellow>Aktion: Gasventil</yellow>", () ->
                apply.accept(new BlockMark(data.x(), data.y(), data.z(), data.hazard(), data.safe(), "valve")),
                "<gray>Der Hebel, der in Mission 1 das Gas abdreht.</gray>");
        menu.button(16, Material.BARRIER, "<red>Markierung entfernen</red>", () ->
                apply.accept(new BlockMark(data.x(), data.y(), data.z(), null, null, null)));
        menu.open(session.player);
    }

    private void openHazardChooser(EditSession session, Consumer<String> choice) {
        Menu menu = new Menu("<red>Gefahr wählen</red>");
        int slot = 0;
        for (Map.Entry<String, Hazard> entry : session.hazards.entrySet()) {
            if (slot >= 44) {
                break;
            }
            menu.button(slot++, Material.REDSTONE_TORCH, "<white>" + entry.getValue().title() + "</white>",
                    () -> choice.accept(entry.getKey()), "<gray>" + entry.getKey() + "</gray>");
        }
        menu.button(45, Material.LIME_DYE, "<green>Neue Gefahr</green>", () ->
                ask(session, "Titel der Gefahr (z. B. „Fluchtweg zugestellt“)?", title ->
                        ask(session, "Erklärung, die nach dem Finden erscheint?", explanation -> {
                            String id = uniqueKey(slug(title), session.hazards::containsKey);
                            session.hazards.put(id, new Hazard(title, explanation));
                            choice.accept(id);
                        })));
        menu.button(53, Material.BARRIER, "<gray>Keine Gefahr</gray>", () -> choice.accept(null));
        menu.open(session.player);
    }

    private void openSafeChooser(EditSession session, Consumer<String> choice) {
        Menu menu = new Menu("<green>Fehlalarm-Text wählen</green>");
        int slot = 0;
        for (Map.Entry<String, String> entry : session.safe.entrySet()) {
            if (slot >= 44) {
                break;
            }
            menu.button(slot++, Material.LIME_DYE, "<white>" + entry.getKey() + "</white>",
                    () -> choice.accept(entry.getKey()), "<gray>" + entry.getValue() + "</gray>");
        }
        menu.button(45, Material.LIME_DYE, "<green>Neuer Text</green>", () ->
                ask(session, "Was soll man lesen, wenn man das fälschlich meldet?", text -> {
                    String id = uniqueKey(slug(text.length() > 24 ? text.substring(0, 24) : text), session.safe::containsKey);
                    session.safe.put(id, text);
                    choice.accept(id);
                }));
        menu.button(53, Material.BARRIER, "<gray>Kein Fehlalarm-Text</gray>", () -> choice.accept(null));
        menu.open(session.player);
    }

    private void openHazardList(EditSession session) {
        Menu menu = new Menu("<red>Gefahren und Fehlalarme</red>");
        int slot = 0;
        for (Map.Entry<String, Hazard> entry : session.hazards.entrySet()) {
            if (slot >= 27) {
                break;
            }
            menu.button(slot++, Material.REDSTONE_TORCH, "<white>" + entry.getValue().title() + "</white>",
                    () -> ask(session, "Neue Erklärung für „" + entry.getValue().title() + "“?", explanation ->
                            session.hazards.put(entry.getKey(), new Hazard(entry.getValue().title(), explanation))),
                    "<gray>" + entry.getValue().explanation() + "</gray>", "<yellow>Klicken: Erklärung ändern</yellow>");
        }
        slot = 27;
        for (Map.Entry<String, String> entry : session.safe.entrySet()) {
            if (slot >= 53) {
                break;
            }
            menu.button(slot++, Material.LIME_DYE, "<white>" + entry.getKey() + "</white>",
                    () -> ask(session, "Neuer Fehlalarm-Text?", text -> session.safe.put(entry.getKey(), text)),
                    "<gray>" + entry.getValue() + "</gray>", "<yellow>Klicken: Text ändern</yellow>");
        }
        menu.open(session.player);
    }

    private void openFireClassChooser(EditSession session, Consumer<String> choice) {
        Menu menu = new Menu("<gold>Brandklasse</gold>");
        String[][] classes = {{"a", "A – feste Stoffe (Papier, Holz)"}, {"b", "B – Flüssigkeiten"}, {"c", "C – Gase"},
                {"d", "D – Metalle"}, {"f", "F – Speisefette"}, {"elektro", "Elektrogerät"}};
        Material[] icons = {Material.PAPER, Material.POTION, Material.GLASS_BOTTLE, Material.IRON_INGOT,
                Material.HONEY_BOTTLE, Material.REDSTONE};
        for (int i = 0; i < classes.length; i++) {
            String id = classes[i][0];
            menu.button(10 + i, icons[i], "<gold>" + classes[i][1] + "</gold>", () -> choice.accept(id));
        }
        menu.open(session.player);
    }

    private void openSolutionChooser(EditSession session, Consumer<String> choice) {
        Menu menu = new Menu("<gold>Wie wird es gelöscht?</gold>");
        menu.button(11, Material.WATER_BUCKET, "<white>Passender Löscher</white>", () -> choice.accept(null),
                "<gray>Jeder Löscher, der zur Brandklasse passt.</gray>");
        menu.button(13, Material.IRON_TRAPDOOR, "<white>Deckel drauf</white>", () -> choice.accept("lid"),
                "<gray>Sauerstoff entziehen: Topfdeckel aufsetzen.</gray>",
                "<gray>Brennt weiter, bis der Deckel kommt.</gray>");
        menu.button(15, Material.LEVER, "<white>Gasventil zu</white>", () -> choice.accept("valve"),
                "<gray>Brennstoff entziehen: Hebel mit Aktion „Gasventil“.</gray>",
                "<gray>Brennt weiter, bis das Ventil zu ist.</gray>");
        menu.open(session.player);
    }

    private void openMissionChooser(EditSession session, Consumer<String> choice) {
        Menu menu = new Menu("<gold>Mission wählen</gold>");
        int slot = 0;
        for (MissionInfo info : missions.values().stream().sorted(Comparator.comparingInt(MissionInfo::number)).toList()) {
            ItemStack icon = items.get(info.icon()).map(items::create).orElse(ItemStack.of(Material.FILLED_MAP));
            menu.button(slot++, Menu.relabel(icon, "<gold>" + info.number() + " · " + info.title() + "</gold>",
                    List.of("<gray>" + info.id() + "</gray>")), () -> {
                session.player.closeInventory();
                choice.accept(info.id());
            });
        }
        menu.open(session.player);
    }

    // ---------------------------------------------------------------------------------------------------------
    // Helpers

    private void handled(Player player) {
        lastHandled.put(player.getUuid(), System.currentTimeMillis());
    }

    private boolean recentlyHandled(Player player) {
        Long last = lastHandled.get(player.getUuid());
        return last != null && System.currentTimeMillis() - last < ECHO_MILLIS;
    }

    /** Minestom reports the cursor relative to the block; accept absolute values too, to be safe. */
    private static Point relative(Point cursor, Point block) {
        if (cursor == null) {
            return new Vec(0.5, 0.5, 0.5);
        }
        boolean absolute = Math.abs(cursor.x()) > 1.5 || Math.abs(cursor.y()) > 1.5 || Math.abs(cursor.z()) > 1.5;
        return absolute ? cursor.sub(block.blockX(), block.blockY(), block.blockZ()) : cursor;
    }

    /** Height of the block's top surface above its bottom: 0.5 for a bottom slab, 1 for full blocks. */
    private static double top(Block block) {
        double end = block.collisionShape().relativeEnd().y();
        return end > 0 && end <= 1.5 ? end : 1;
    }

    private static double snap(double value) {
        return Math.round(value * 16) / 16.0;
    }

    private static float snap(float yaw, float step) {
        return EditSession.normalize(Math.round(yaw / step) * step);
    }

    /** Yaw that makes an object's front face the player. */
    private static float facePlayer(Player player) {
        return snap(player.getPosition().yaw() + 180, 90);
    }

    private static float yaw(Direction direction) {
        return switch (direction) {
            case SOUTH -> 0;
            case WEST -> 90;
            case NORTH -> 180;
            case EAST -> -90;
            default -> 0;
        };
    }

    private static String solutionName(String solution) {
        return solution == null ? "passender Löscher" : solution.equals("lid") ? "Deckel" : "Gasventil";
    }

    static String slug(String text) {
        String ascii = Normalizer.normalize(text.toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss"), Normalizer.Form.NFD)
                .replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        return ascii.isEmpty() ? "eintrag" : ascii.length() > 32 ? ascii.substring(0, 32) : ascii;
    }

    private static String uniqueKey(String base, Predicate<String> taken) {
        String key = base;
        for (int i = 2; taken.test(key); i++) {
            key = base + "_" + i;
        }
        return key;
    }

    private static net.kyori.adventure.text.Component text(String miniMessage) {
        return MiniMessage.miniMessage().deserialize(miniMessage);
    }

    private static void say(Player player, String miniMessage) {
        player.sendMessage(text(miniMessage));
    }
}
