package org.dynmap.hdmap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.dynmap.common.BiomeMap;
import org.dynmap.renderer.DynmapBlockState;
import org.junit.jupiter.api.Test;

class MinecraftBlockColorTest {
    private static DynmapBlockState state(String block, String properties) {
        return new DynmapBlockState.Builder().setBlockName("minecraft:" + block).setStateName(properties).build();
    }

    private static void assertColor(String block, String properties, int expected) {
        var state = state(block, properties);
        int face = TexturePack.applyMinecraftTint(7, state, 0);
        assertEquals(7 + TexturePack.COLORMOD_MULTTONED * TexturePack.COLORMOD_MULT_INTERNAL, face);
        TexturePack.registerMinecraftState(state, new int[]{face}, TexturePack.BlockTransparency.TRANSPARENT);
        assertEquals(expected, HDBlockStateTextureMap.getByBlockState(state).colorMult, state.toString());
    }

    @Test
    void worldColorsForAllStemAgesAndLilyPads() {
        int[] colors = {0x00FF00, 0x20F704, 0x40EF08, 0x60E70C, 0x80DF10, 0xA0D714, 0xC0CF18, 0xE0C71C};
        for (String block : new String[]{"melon_stem", "pumpkin_stem"}) {
            for (int age = 0; age < colors.length; age++) assertColor(block, "age=" + age, colors[age]);
            assertColor("attached_" + block, "facing=north", colors[7]);
        }
        assertColor("lily_pad", "", 0x208030);
    }

    @Test
    void onlyRegisteredLayersReceiveGrassTint() {
        for (String block : new String[]{"pink_petals", "wildflowers"}) {
            var flower = state(block, "facing=north,flower_amount=1");
            assertEquals(7, TexturePack.applyMinecraftTint(7, flower, 0));
            assertEquals(7 + TexturePack.COLORMOD_GRASSTONED * TexturePack.COLORMOD_MULT_INTERNAL,
                    TexturePack.applyMinecraftTint(7, flower, 1));
        }
        assertEquals(7, TexturePack.applyMinecraftTint(7, state("unknown", ""), 0));
    }

    @Test
    void dryFoliageUsesItsOwnMapAndBiomeOverride() {
        var biome = new BiomeMap("TEST_DRY", 0.6, 0.7, "test:dry");
        int[] colors = new int[65536];
        colors[biome.biomeLookup()] = 0xFF874321;
        biome.setFoliageColorOverride(0x00FF00);
        assertEquals(0x874321, biome.getDryFoliageColor(colors));
        assertEquals(0x5C3C32, biome.getDryFoliageColor(null));
        biome.setDryFoliageColorOverride(0x7B5334);
        assertEquals(0x7B5334, biome.getDryFoliageColor(colors));
    }
}
