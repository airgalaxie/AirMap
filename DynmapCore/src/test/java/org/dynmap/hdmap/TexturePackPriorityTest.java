package org.dynmap.hdmap;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.dynmap.DynmapCore;
import org.dynmap.resources.MinecraftResourceProvider;
import org.dynmap.resources.ZipMinecraftResourceProvider;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TexturePackPriorityTest {
    private static final String STONE = "assets/minecraft/textures/block/stone.png";
    private static final String DIRT = "assets/minecraft/textures/block/dirt.png";
    private static final String MODEL = "assets/minecraft/models/block/stone.json";
    private static final String STATE = "assets/minecraft/blockstates/stone.json";

    @Test
    void clientWinsOverPlatformButModAssetsRemainAvailable(@TempDir Path root) throws IOException {
        String cache = System.getenv("AIRMAP_MINECRAFT_TEST_CACHE");
        Assumptions.assumeTrue(cache != null && !cache.isBlank());
        Path mod = root.resolve("mod.jar");
        archive(mod, 2, List.of(STONE, "assets/example/textures/block/extra.png"));
        DynmapCore core = new DynmapCore();
        core.setDataFolder(Path.of(cache).toFile());
        core.setMinecraftResourceProvider(new ZipMinecraftResourceProvider(mod));
        TexturePackLoader loader = new TexturePackLoader(root.resolve("standard").toFile(), core);
        try {
            check(loader, STONE, 0x89); // PNG signature from the real client
            check(loader, "assets/example/textures/block/extra.png", 2);
        } finally {
            loader.close();
        }
    }

    @Test
    void onlySelectedCustomTexturesOverrideClient(@TempDir Path root) throws IOException {
        Path client = root.resolve("client.jar");
        archive(client, 1, List.of(STONE, DIRT, MODEL, STATE));
        DynmapCore core = new DynmapCore() {
            private final MinecraftResourceProvider resources = new ZipMinecraftResourceProvider(client);
            @Override public MinecraftResourceProvider getMinecraftResourceProvider() { return resources; }
        };
        List<String> entries = List.of(STONE, MODEL, STATE);
        for (String name : List.of("standard", "minecraft", "custom", "custom.zip")) {
            Path pack = root.resolve(name);
            if (name.endsWith(".zip")) {
                archive(pack, 2, entries);
            } else {
                for (String entry : entries) {
                    Path file = pack.resolve(entry);
                    Files.createDirectories(file.getParent());
                    Files.write(file, new byte[]{2});
                }
            }
            TexturePackLoader loader = new TexturePackLoader(pack.toFile(), core);
            try {
                check(loader, STONE, name.startsWith("custom") ? 2 : 1);
                check(loader, DIRT, 1);
                check(loader, MODEL, 1);
                check(loader, STATE, 1);
            } finally {
                loader.close();
            }
        }
    }

    private static void check(TexturePackLoader loader, String path, int expected) throws IOException {
        try (InputStream stream = loader.openTPResource(path)) {
            assertEquals(expected, stream.read(), path);
        }
    }

    private static void archive(Path path, int marker, List<String> entries) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write(marker);
                zip.closeEntry();
            }
        }
    }
}
