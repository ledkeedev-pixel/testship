package ancientships;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collection;
import java.util.zip.*;

/** Zips every ship folder's model and texture into one resource pack. */
final class PackBuilder {
    static void build(Collection<ShipType> types, File out) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(out))) {
            put(zip, "pack.mcmeta", "{\"pack\":{\"description\":\"Ancient ships\",\"min_format\":[69,0],\"max_format\":[999,0]}}");
            for (ShipType t : types) {
                String ref = "ancientships:item/" + t.id;
                JsonObject model = JsonParser.parseString(Files.readString(new File(t.folder, "model.json").toPath())).getAsJsonObject();
                // Rebuild from live seat coordinates, including old installed model files.
                if (model.has("ancientships_custom_fittings")) {
                    // This model draws its own benches and ladders; just drop the private markers.
                    model.remove("ancientships_custom_fittings");
                    for (JsonElement element : model.getAsJsonArray("elements")) {
                        element.getAsJsonObject().remove("ancientships_seat");
                        element.getAsJsonObject().remove("ancientships_ladder");
                    }
                } else {
                    LadderModel.decorate(model, t, false);
                    SeatModel.decorate(model, t, false);
                }
                JsonObject textures = model.getAsJsonObject("textures");
                for (String key : textures.keySet().toArray(new String[0])) textures.addProperty(key, ref);
                // shrink the ship so it fits in an inventory slot
                JsonObject display = model.has("display") ? model.getAsJsonObject("display") : new JsonObject();
                display.add("gui", JsonParser.parseString("{\"rotation\":[30,45,0],\"scale\":[0.35,0.35,0.35]}"));
                model.add("display", display);
                put(zip, "assets/ancientships/models/item/" + t.id + ".json", model.toString());
                put(zip, "assets/ancientships/items/" + t.id + ".json",
                        "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + ref + "\"}}");
                ZipEntry image = new ZipEntry("assets/ancientships/textures/item/" + t.id + ".png");
                image.setTime(0L); zip.putNextEntry(image);
                Files.copy(new File(t.folder, "texture.png").toPath(), zip);
            }
        }
    }

    private static void put(ZipOutputStream zip, String path, String text) throws IOException {
        ZipEntry entry=new ZipEntry(path); entry.setTime(0L); zip.putNextEntry(entry);
        zip.write(text.getBytes(StandardCharsets.UTF_8));
    }
}
