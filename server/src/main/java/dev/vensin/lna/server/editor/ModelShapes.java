package dev.vensin.lna.server.editor;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.vensin.lna.server.item.CustomItem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Surface heights of the item models, read from the bundled resource pack: how high something put on top of an
 * object has to stand, e.g. 12.5/16 for the desk. The surface is the highest element that covers the centre of the
 * model, so a monitor at the back of the desk does not count, the desk top does.
 */
final class ModelShapes {

    private final Map<String, Double> surfaces = new HashMap<>();

    static ModelShapes read(byte[] pack, Collection<CustomItem> items) throws IOException {
        Map<String, byte[]> files = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(pack))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().endsWith(".json")) {
                    files.put(entry.getName(), zip.readAllBytes());
                }
            }
        }
        ModelShapes shapes = new ModelShapes();
        for (CustomItem item : items) {
            JsonObject model = model(files, item.model());
            if (model != null) {
                shapes.surfaces.put(item.id(), surface(model));
            }
        }
        return shapes;
    }

    /** Height above the object's bottom in blocks; 1 when the model is unknown. */
    double surface(String itemId) {
        return surfaces.getOrDefault(itemId, 1.0);
    }

    /** Follows the item definition (assets/ns/items/x.json) to the model file it names. */
    private static JsonObject model(Map<String, byte[]> files, String itemModel) {
        JsonObject definition = json(files, path(itemModel, "items"));
        if (definition == null || !(definition.get("model") instanceof JsonObject reference)
                || !reference.has("model")) {
            return null;
        }
        return json(files, path(reference.get("model").getAsString(), "models"));
    }

    private static String path(String id, String folder) {
        int colon = id.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : id.substring(0, colon);
        return "assets/" + namespace + "/" + folder + "/" + id.substring(colon + 1) + ".json";
    }

    private static JsonObject json(Map<String, byte[]> files, String path) {
        byte[] data = files.get(path);
        return data == null ? null : JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static double surface(JsonObject model) {
        double centre = 0;
        double highest = 0;
        if (model.get("elements") instanceof JsonArray elements) {
            for (JsonElement element : elements) {
                JsonArray from = element.getAsJsonObject().getAsJsonArray("from");
                JsonArray to = element.getAsJsonObject().getAsJsonArray("to");
                double top = to.get(1).getAsDouble();
                highest = Math.max(highest, top);
                boolean coversCentre = from.get(0).getAsDouble() < 8 && to.get(0).getAsDouble() > 8
                        && from.get(2).getAsDouble() < 8 && to.get(2).getAsDouble() > 8;
                if (coversCentre) {
                    centre = Math.max(centre, top);
                }
            }
        }
        return (centre > 0 ? centre : highest) / 16.0;
    }
}
