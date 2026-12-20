package org.dynmap.hdmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import org.dynmap.resources.MinecraftResourceProvider;
import org.junit.jupiter.api.Test;

/** Chest textures must follow Minecraft's local_time item-model selection. */
class MinecraftChestSeasonTextureTest {
    private static final String CHEST_ITEM_MODEL = """
            {"model":{"type":"minecraft:select","cases":[
              {"model":{"type":"minecraft:special","base":"minecraft:item/chest",
                        "model":{"type":"minecraft:chest","texture":"minecraft:christmas"}},
               "when":["12-24","12-25","12-26"]}],
             "fallback":{"type":"minecraft:special","base":"minecraft:item/chest",
                         "model":{"type":"minecraft:chest","texture":"minecraft:normal"}},
             "pattern":"MM-dd","property":"minecraft:local_time"}}
            """;

    private static final String TRAPPED_CHEST_ITEM_MODEL = CHEST_ITEM_MODEL
            .replace("minecraft:item/chest", "minecraft:item/trapped_chest")
            .replace("\"minecraft:normal\"", "\"minecraft:trapped\"");

    private static String texture(String model, LocalDate date) {
        var root = JsonParser.parseString(model).getAsJsonObject();
        var special = MinecraftModelLoader.selectSpecial(root.get("model"), Map.of(), date);
        return special.model().get("texture").getAsString();
    }

    @Test
    void chestTexturesFollowMinecraftChristmasRange() {
        assertEquals("minecraft:normal", texture(CHEST_ITEM_MODEL, LocalDate.of(2026, 12, 23)));
        for (int day = 24; day <= 26; day++) {
            assertEquals("minecraft:christmas", texture(CHEST_ITEM_MODEL, LocalDate.of(2026, 12, day)));
        }
        assertEquals("minecraft:normal", texture(CHEST_ITEM_MODEL, LocalDate.of(2026, 12, 27)));
        assertEquals("minecraft:trapped", texture(TRAPPED_CHEST_ITEM_MODEL, LocalDate.of(2026, 12, 23)));
        assertEquals("minecraft:christmas", texture(TRAPPED_CHEST_ITEM_MODEL, LocalDate.of(2026, 12, 25)));
    }

    @Test
    void christmasTextureKeepsDoubleChestSuffixes() throws Exception {
        try (var input = MinecraftChestSeasonTextureTest.class.getResourceAsStream(
                "/minecraft-model-layers/chest.json")) {
            var geometry = JsonParser.parseReader(new InputStreamReader(input, StandardCharsets.UTF_8))
                    .getAsJsonObject();
            assertEquals("minecraft:entity/chest/christmas",
                    MinecraftModelLoader.modelLayerTexture("minecraft:entity/chest/christmas", geometry,
                            Map.of("type", "single")));
            assertEquals("minecraft:entity/chest/christmas_left",
                    MinecraftModelLoader.modelLayerTexture("minecraft:entity/chest/christmas", geometry,
                            Map.of("type", "left")));
            assertEquals("minecraft:entity/chest/christmas_right",
                    MinecraftModelLoader.modelLayerTexture("minecraft:entity/chest/christmas", geometry,
                            Map.of("type", "right")));
        }
    }

    @Test
    void blockStateSelectsStillUseTheirBlockStateProperty() {
        String model = """
                {"type":"minecraft:select","block_state_property":"type","cases":[
                  {"when":"left","model":{"type":"minecraft:special",
                    "model":{"type":"minecraft:chest","texture":"left"}}}],
                 "fallback":{"type":"minecraft:special",
                    "model":{"type":"minecraft:chest","texture":"normal"}}}
                """;
        var root = JsonParser.parseString(model);
        var special = MinecraftModelLoader.selectSpecial(root, Map.of("type", "left"),
                LocalDate.of(2026, 12, 24));
        assertEquals("left", special.model().get("texture").getAsString());
    }

    @Test
    void cachedModelsCanNotOutliveALocalTimeSelection() throws Exception {
        MinecraftResourceProvider resources = new MinecraftResourceProvider() {
            @Override public java.util.Set<String> list(String pathPrefix, String suffix) { return java.util.Set.of(); }
            @Override public InputStream open(String id) throws IOException { throw new IOException(id); }
            @Override public String fingerprint() { return "test"; }
        };
        assertNotEquals(RenderResourceCache.fingerprint(resources, LocalDate.of(2026, 12, 23)),
                RenderResourceCache.fingerprint(resources, LocalDate.of(2026, 12, 24)));
    }
}
