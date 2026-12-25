package org.dynmap.hdmap.renderer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.BitSet;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.dynmap.renderer.DynmapBlockState;
import org.dynmap.renderer.MapDataContext;
import org.dynmap.utils.PatchDefinition;
import org.dynmap.utils.PatchDefinitionFactory;
import org.junit.jupiter.api.Test;

class FluidStateRendererTest {
    @Test
    void waterloggedStairsHideOnlyFullyCoveredSidesAtBothFluidHeights() {
        var factory = new PatchDefinitionFactory();
        var renderer = new FluidStateRenderer();
        renderer.initializeRenderer(factory, "minecraft:water", new BitSet(), Map.of());
        // Minecraft 26.4.1 FluidRenderer.shouldRenderFace with air on all four sides.
        // Same corner heights across different shapes also exercise mesh cache separation.
        for (boolean full : new boolean[] {false, true}) {
            for (String half : new String[] {"top", "bottom"}) {
                String[] directions = {"north", "east", "south", "west"};
                for (int i = 0; i < directions.length; i++) {
                    for (String shape : new String[] {"straight", "inner_left", "inner_right", "outer_left", "outer_right"}) {
                        String state = "facing=" + directions[i] + ",half=" + half + ",shape=" + shape + ",waterlogged=true";
                        var stair = new DynmapBlockState.Builder().setBlockName("minecraft:test_stairs")
                                .setStateName(state).setWaterlogged().build();
                        var expected = new HashSet<>(Set.of(directions));
                        if (!shape.startsWith("outer")) expected.remove(directions[i]);
                        if (shape.equals("inner_left")) expected.remove(directions[(i + 3) % 4]);
                        if (shape.equals("inner_right")) expected.remove(directions[(i + 1) % 4]);
                        var actual = new HashSet<String>();
                        for (var patch : renderer.getRenderPatchList(new StairContext(factory, stair, full))) {
                            var face = (PatchDefinition) patch;
                            if (face.x0 == face.xu && face.x0 == face.xv) actual.add(face.x0 == 0 ? "west" : "east");
                            if (face.z0 == face.zu && face.z0 == face.zv) actual.add(face.z0 == 0 ? "north" : "south");
                        }
                        assertEquals(expected, actual, state + ", full=" + full);
                    }
                }
            }
        }
    }

    private record StairContext(PatchDefinitionFactory getPatchFactory, DynmapBlockState getBlockType,
                                boolean full) implements MapDataContext {
        @Override public DynmapBlockState getBlockTypeAt(int x, int y, int z) {
            return full && x == 0 && y == 1 && z == 0 ? getBlockType : DynmapBlockState.AIR;
        }
        @Override public Object getBlockTileEntityField(String field) { return null; }
        @Override public Object getBlockTileEntityFieldAt(String field, int x, int y, int z) { return null; }
        @Override public int getX() { return 0; }
        @Override public int getY() { return 0; }
        @Override public int getZ() { return 0; }
    }

    @Test
    void liquidBlockLevelsMapToMinecraftFluidAmounts() {
        DynmapBlockState source = water("level=0", null, 0);
        assertEquals(8.0 / 9.0, FluidStateRenderer.getOwnHeight(source));
        for (int level = 1; level <= 7; level++) {
            assertEquals((8.0 - level) / 9.0,
                    FluidStateRenderer.getOwnHeight(water("level=" + level, source, level)));
        }
        assertEquals(8.0 / 9.0, FluidStateRenderer.getOwnHeight(water("level=8", source, 8)),
                "falling fluid keeps amount 8");
        assertEquals(8.0 / 9.0, FluidStateRenderer.getOwnHeight(water("level=15", source, 15)),
                "all falling LiquidBlock levels keep amount 8");
    }

    @Test
    void cornerUsesMinecraftWeightedAverage() {
        DynmapBlockState source = water("level=0", null, 0);
        DynmapBlockState air = DynmapBlockState.AIR;
        double ownHeight = 8.0 / 9.0;
        assertEquals((ownHeight * 10.0) / 12.0, FluidStateRenderer.getCornerHeight(
                source, ownHeight, 0.0, 0.0, air, air));
        assertEquals((ownHeight * 20.0) / 22.0, FluidStateRenderer.getCornerHeight(
                source, ownHeight, 0.0, ownHeight, air, air));
        assertEquals(1.0, FluidStateRenderer.getCornerHeight(
                source, ownHeight, 1.0, 0.0, air, air));
    }

    private static DynmapBlockState water(String stateName, DynmapBlockState base, int stateIndex) {
        DynmapBlockState.Builder builder = new DynmapBlockState.Builder()
                .setBlockName("test:water_" + System.identityHashCode(FluidStateRendererTest.class))
                .setStateName(stateName)
                .setStateIndex(stateIndex);
        if (base != null) builder.setBaseState(base);
        return builder.build();
    }
}
