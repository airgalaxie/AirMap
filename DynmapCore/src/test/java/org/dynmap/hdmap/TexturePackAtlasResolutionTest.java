package org.dynmap.hdmap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TexturePackAtlasResolutionTest {
    @Test
    void magnificationPreservesTexelColorsAndAlpha() {
        int a = 0xffff0000, b = 0x8000ff00, c = 0x00000000, d = 0xff0000ff;
        int[] pixels = new int[9];
        TexturePack.scaleTerrainPNGSubImage(2, 3, new int[] {a, b, c, d}, pixels);
        assertArrayEquals(new int[] {a, b, b, c, d, d, c, d, d}, pixels);
    }

    @Test
    void resamplingKeepsUvAddressedAtlasAtItsOwnResolution() throws Exception {
        HDBlockStateTextureMap.initializeTable();
        TexturePack source = allocate(TexturePack.class);
        int[] blockTile = new int[16 * 16];
        int[] atlas = new int[64 * 64];
        for (int i = 0; i < atlas.length; i++) atlas[i] = i;

        set(source, "native_scale", 16);
        int[][] tiles = new int[512][];
        tiles[0] = blockTile;
        tiles[1] = atlas;
        set(source, "tile_argb", tiles);
        set(source, "nativeResolutionTiles", Set.of(1));

        // Let the copy constructor initialize the final scaling lock.
        var constructor = TexturePack.class.getDeclaredConstructor(TexturePack.class);
        constructor.setAccessible(true);
        TexturePack pack = constructor.newInstance(source);
        set(pack, "blank", blockTile);
        set(pack, "scaled_textures", new HashMap<>());

        TexturePack scaled = pack.resampleTexturePack(4);

        assertEquals(4 * 4, scaled.getTileARGB(0).length);
        assertArrayEquals(atlas, scaled.getTileARGB(1));
    }

    @SuppressWarnings("unchecked")
    private static <T> T allocate(Class<T> type) throws Exception {
        Field field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return (T) ((sun.misc.Unsafe) field.get(null)).allocateInstance(type);
    }

    private static void set(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

}
