package org.dynmap.hdmap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.dynmap.renderer.DynmapBlockState;
import org.junit.jupiter.api.Test;

class RedstoneTintTest {
    @Test
    void matchesMinecraftWireColorsAndLeavesUntintedFacesAlone() {
        int[] colors = {
            0x4C0000, 0x700000, 0x7A0000, 0x840000, 0x8E0000, 0x990000, 0xA30000, 0xAD0000,
            0xB70000, 0xC10000, 0xCC0000, 0xD60000, 0xE00000, 0xEA0600, 0xF41B00, 0xFF3200
        };
        for (int power = 0; power < colors.length; power++) {
            var state = new DynmapBlockState.Builder().setBlockName("minecraft:redstone_wire")
                    .setStateName("east=side,north=none,power=" + power + ",south=none,west=side").build();
            int wire = TexturePack.applyMinecraftTint(7, state, 0);
            assertEquals(7 + TexturePack.COLORMOD_MULTTONED * TexturePack.COLORMOD_MULT_INTERNAL, wire);
            assertEquals(8, TexturePack.applyMinecraftTint(8, state, -1));
            TexturePack.registerMinecraftState(state, new int[]{wire, 8}, TexturePack.BlockTransparency.TRANSPARENT);
            assertEquals(colors[power], HDBlockStateTextureMap.getByBlockState(state).colorMult, "power=" + power);
        }
    }
}
