package org.dynmap.hdmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.dynmap.DynmapCore;
import org.dynmap.renderer.DynmapBlockState;
import org.dynmap.resources.MinecraftClientResources;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/** Verifies representative static block models directly against the configured Minecraft client resources. */
class MinecraftStaticModelIntegrationTest {
    @Test
    void loadsFullPartialOrientedAndMultipartModelsAndKeepsResourceBoundary() throws Exception {
        String cache = System.getenv("AIRMAP_MINECRAFT_TEST_CACHE");
        Assumptions.assumeTrue(cache != null && !cache.isBlank(), "actual-client test cache was not requested");
        DynmapCore core = new DynmapCore();
        core.setDataFolder(Path.of(cache).toFile());
        core.setMinecraftVersion(MinecraftClientResources.configuredVersion());

        DynmapBlockState stone = state("minecraft:stone", "", true);
        DynmapBlockState[] seamlessCubes = {
                state("minecraft:ice", "", false), state("minecraft:frosted_ice", "age=0", false),
                state("minecraft:brittle_ice", "age=3", false), state("minecraft:glass", "", false),
                state("minecraft:tinted_glass", "", false), state("minecraft:red_stained_glass", "", false)
        };
        DynmapBlockState packedIce = state("minecraft:packed_ice", "", true);
        DynmapBlockState heavyCore = state("minecraft:heavy_core", "", false);
        DynmapBlockState stairsEast = state("minecraft:oak_stairs",
                "facing=east,half=bottom,shape=straight,waterlogged=false", false);
        DynmapBlockState stairsNorth = new DynmapBlockState.Builder().setBaseState(stairsEast).setStateIndex(1)
                .setBlockName("minecraft:oak_stairs")
                .setStateName("facing=north,half=bottom,shape=straight,waterlogged=false").build();
        DynmapBlockState wetStairsWest = variant(stairsEast, 2,
                "facing=west,half=bottom,shape=straight,waterlogged=true");
        DynmapBlockState fence = state("minecraft:oak_fence",
                "east=true,north=false,south=true,waterlogged=false,west=false", false);
        DynmapBlockState chest = state("minecraft:chest", "facing=north,type=single,waterlogged=false", false);
        DynmapBlockState chestLeft = variant(chest, 1,
                "facing=north,type=left,waterlogged=false");
        DynmapBlockState chestRight = variant(chest, 2,
                "facing=north,type=right,waterlogged=false");
        DynmapBlockState copperChest = state("minecraft:copper_chest", "facing=north,type=single,waterlogged=false", false);
        DynmapBlockState shulkerBox = state("minecraft:shulker_box", "facing=up", false);
        DynmapBlockState bell = state("minecraft:bell",
                "attachment=floor,facing=east,powered=false", false);
        DynmapBlockState statue = state("minecraft:copper_golem_statue",
                "copper_golem_pose=standing,facing=north", false);
        DynmapBlockState redMushroomUp = mushroom("minecraft:red_mushroom_block", true);
        DynmapBlockState redMushroomDown = mushroomVariant(redMushroomUp, false);
        DynmapBlockState brownMushroomUp = mushroom("minecraft:brown_mushroom_block", true);
        DynmapBlockState brownMushroomDown = mushroomVariant(brownMushroomUp, false);
        DynmapBlockState torch = state("minecraft:torch", "", false);
        DynmapBlockState wallTorchEast = state("minecraft:wall_torch", "facing=east", false);
        DynmapBlockState icicleDown = state("minecraft:icicle",
                "attached=false,thickness=tip,vertical_direction=down", false);
        DynmapBlockState icicleUp = variant(icicleDown, 1,
                "attached=false,thickness=tip,vertical_direction=up");
        DynmapBlockState[] standing = new DynmapBlockState[16];
        DynmapBlockState[] hanging = new DynmapBlockState[16];
        DynmapBlockState[] attached = new DynmapBlockState[16];
        for (int i = 0; i < 16; i++) {
            String rotation = "rotation=" + i + ",waterlogged=false";
            standing[i] = i == 0 ? state("minecraft:pale_oak_sign", rotation, false)
                    : variant(standing[0], i, rotation);
            hanging[i] = i == 0 ? state("minecraft:pale_oak_hanging_sign", "attached=false," + rotation, false)
                    : variant(hanging[0], i, "attached=false," + rotation);
            attached[i] = variant(hanging[0], 16 + i, "attached=true," + rotation);
        }

        HDBlockStateTextureMap.initializeTable();
        TexturePack.resetFiles();
        HDBlockModels.models_by_id_data = new HDBlockModel[DynmapBlockState.getGlobalIndexMax() + 1];
        new MinecraftModelLoader(core.getMinecraftResourceProvider(), HDBlockModels.getPatchDefinitionFactory()).load();

        for (DynmapBlockState cube : seamlessCubes) {
            int[] faces = HDBlockStateTextureMap.getByBlockState(cube).faces;
            assertEquals(6, faces.length, cube.toString());
            for (int face : faces) {
                assertEquals(TexturePack.COLORMOD_CULL_SAME_BLOCK, face / TexturePack.COLORMOD_MULT_INTERNAL,
                        cube.toString());
            }
        }
        assertEquals(0, firstTexture(packedIce) / TexturePack.COLORMOD_MULT_INTERNAL);
        assertEquals(6, patches(stone).length, "full cube control model");
        assertEquals(6, patches(heavyCore).length, "partial heavy-core model");
        assertTrue(patches(stairsEast).length > 6, "oriented stair model");
        assertTrue(patches(stairsNorth).length > 6, "rotated stair model");
        // A 180° Y rotation must keep the waterlogged stair faces exactly on the half-block grid.
        assertEquals(patches(stairsEast).length, patches(wetStairsWest).length);
        for (var face : patches(wetStairsWest)) {
            for (double coordinate : new double[] {face.x0, face.z0, face.xu, face.zu, face.xv, face.zv}) {
                assertEquals(Math.rint(coordinate * 2) / 2, coordinate, 0.0);
            }
        }
        assertTrue(patches(fence).length > 6, "multipart fence model");
        assertEquals(18, patches(chest).length, "Minecraft chest model layer");
        assertEquals(0.0, minZ(patches(chest)), 1.0e-9,
                "north-facing chest lock must sit flush with its block's north face");
        assertEquals(15.0 / 16.0, maxZ(patches(chest)), 1.0e-9,
                "north-facing chest body must retain its vanilla bounds");
        assertEquals(15, patches(chestLeft).length, "Minecraft double-chest left layer");
        assertEquals(15, patches(chestRight).length, "Minecraft double-chest right layer");
        assertEquals(1.0 / 16.0, minX(patches(chestLeft)), 1.0e-9,
                "north-facing left half must close the positive-X seam");
        assertEquals(1.0, maxX(patches(chestLeft)), 1.0e-9,
                "north-facing left half must reach its positive-X block edge");
        assertEquals(0.0, minX(patches(chestRight)), 1.0e-9,
                "north-facing right half must reach its negative-X block edge");
        assertEquals(15.0 / 16.0, maxX(patches(chestRight)), 1.0e-9,
                "north-facing right half must close the negative-X seam");
        assertTrue(firstTexture(chest) != firstTexture(chestLeft));
        assertTrue(firstTexture(chest) != firstTexture(chestRight));
        assertTrue(firstTexture(chestLeft) != firstTexture(chestRight));
        assertEquals(18, patches(copperChest).length, "Minecraft copper-chest model layer");
        assertEquals(12, patches(shulkerBox).length, "Minecraft shulker-box model layer");
        assertEquals(0.00025, minX(patches(shulkerBox)), 1.0e-9, "special-model translation and scale");
        assertEquals(0.99975, maxX(patches(shulkerBox)), 1.0e-9, "special-model translation and scale");
        assertEquals(28, patches(bell).length, "static bell support plus Minecraft bell model layer");
        assertEquals(54, patches(statue).length, "Minecraft copper-golem standing model layer");
        assertMushroomVerticalFaces(redMushroomUp, redMushroomDown);
        assertMushroomVerticalFaces(brownMushroomUp, brownMushroomDown);
        assertEquals(0.0, minY(patches(torch)), 1.0e-9, "standing torch base");
        assertEquals(10.0 / 16.0, maxY(patches(torch)), 1.0e-9, "standing torch height");
        assertTrue(maxX(patches(wallTorchEast)) > 0.25,
                "east wall torch must lean away from its west wall into +X");
        assertEquals(patches(icicleDown).length, patches(icicleUp).length,
                "upward icicle keeps the complete model");
        assertEquals(1.0 - meanY(patches(icicleDown)), meanY(patches(icicleUp)), 1.0e-9,
                "blockstate z=180 reflects the downward icicle around the block center");
        for (int i = 0; i < 16; i++) {
            double angle = Math.toRadians(22.5 * i);
            // Vanilla board end faces and free chain centres, in model units from the block centre.
            assertSignPair(standing[i], angle, 8, 13 + 1.0 / 3);
            assertSignPair(hanging[i], angle, 7, 5);
            assertSignPair(hanging[i], angle, 5, 13);
            assertSignPair(attached[i], angle, 7, 5);
        }
    }

    private static void assertSignPair(DynmapBlockState state, double angle, double radius, double height) {
        for (int side : new int[] {-1, 1}) {
            double x = 8 + side * radius * Math.cos(angle);
            double z = 8 + side * radius * Math.sin(angle);
            boolean found = false;
            for (var face : patches(state)) {
                double u = (face.umin + face.umax) / 2;
                double v = (face.vmin + face.vmax) / 2;
                // Vanilla templates round coordinates and use a 0.0001 degree offset at rotation 0.
                if (Math.abs(16 * (face.x0 + face.u.x * u + face.v.x * v) - x) < 1e-4
                        && Math.abs(16 * (face.y0 + face.u.y * u + face.v.y * v) - height) < 1e-4
                        && Math.abs(16 * (face.z0 + face.u.z * u + face.v.z * v) - z) < 1e-4) {
                    found = true;
                    break;
                }
            }
            assertTrue(found, state + " missing face centre at " + x + ", " + height + ", " + z);
        }
    }

    private static DynmapBlockState state(String name, String properties, boolean opaque) {
        var builder = new DynmapBlockState.Builder().setBlockName(name).setStateName(properties);
        if (opaque) builder.setAttenuatesLight(15);
        return builder.build();
    }

    private static DynmapBlockState variant(DynmapBlockState base, int stateIndex, String properties) {
        return new DynmapBlockState.Builder().setBaseState(base).setStateIndex(stateIndex)
                .setBlockName(base.blockName).setStateName(properties).build();
    }

    private static int firstTexture(DynmapBlockState state) {
        HDBlockStateTextureMap map = HDBlockStateTextureMap.getByBlockState(state);
        assertNotNull(map, "missing texture map for " + state);
        assertNotNull(map.faces, "missing textures for " + state);
        return map.faces[0];
    }

    private static DynmapBlockState mushroom(String name, boolean up) {
        return state(name, mushroomProperties(up), false);
    }

    private static DynmapBlockState mushroomVariant(DynmapBlockState base, boolean up) {
        return new DynmapBlockState.Builder().setBaseState(base).setStateIndex(1)
                .setBlockName(base.blockName).setStateName(mushroomProperties(up)).build();
    }

    private static String mushroomProperties(boolean up) {
        return "down=" + !up + ",east=false,north=false,south=false,up=" + up + ",west=false";
    }

    private static void assertMushroomVerticalFaces(DynmapBlockState up, DynmapBlockState down) {
        var upPatches = patches(up);
        var downPatches = patches(down);
        assertEquals(0, textureAtY(upPatches, 1.0), "up=true cap must be on top");
        assertEquals(5, textureAtY(upPatches, 0.0), "down=false inside must be on bottom");
        assertEquals(5, textureAtY(downPatches, 1.0), "up=false inside must be on top");
        assertEquals(0, textureAtY(downPatches, 0.0), "down=true cap must be on bottom");
    }

    private static int textureAtY(org.dynmap.utils.PatchDefinition[] patches, double y) {
        return java.util.Arrays.stream(patches)
                .filter(p -> Math.abs(p.y0 - y) < 1.0e-9
                        && Math.abs(p.yu - y) < 1.0e-9 && Math.abs(p.yv - y) < 1.0e-9)
                .mapToInt(p -> p.textureindex).findFirst().orElseThrow();
    }

    private static HDBlockModel model(DynmapBlockState state) {
        return HDBlockModels.models_by_id_data[state.globalStateIndex];
    }

    private static org.dynmap.utils.PatchDefinition[] patches(DynmapBlockState state) {
        HDBlockModel model = model(state);
        assertNotNull(model, "missing model for " + state);
        assertTrue(model instanceof HDBlockPatchModel, "not a patch model for " + state);
        return ((HDBlockPatchModel) model).getPatches();
    }

    private static double minX(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.x0 + p.u.x * p.umin + p.v.x * p.vmin,
                p.x0 + p.u.x * p.umax + p.v.x * p.vmin,
                p.x0 + p.u.x * p.umin + p.v.x * p.vmax,
                p.x0 + p.u.x * p.umax + p.v.x * p.vmax)).min().orElseThrow();
    }

    private static double maxX(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.x0 + p.u.x * p.umin + p.v.x * p.vmin,
                p.x0 + p.u.x * p.umax + p.v.x * p.vmin,
                p.x0 + p.u.x * p.umin + p.v.x * p.vmax,
                p.x0 + p.u.x * p.umax + p.v.x * p.vmax)).max().orElseThrow();
    }

    private static double minY(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.y0 + p.u.y * p.umin + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umin + p.v.y * p.vmax,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmax)).min().orElseThrow();
    }

    private static double maxY(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.y0 + p.u.y * p.umin + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umin + p.v.y * p.vmax,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmax)).max().orElseThrow();
    }

    private static double meanY(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.y0 + p.u.y * p.umin + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmin,
                p.y0 + p.u.y * p.umin + p.v.y * p.vmax,
                p.y0 + p.u.y * p.umax + p.v.y * p.vmax)).average().orElseThrow();
    }

    private static double minZ(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.z0 + p.u.z * p.umin + p.v.z * p.vmin,
                p.z0 + p.u.z * p.umax + p.v.z * p.vmin,
                p.z0 + p.u.z * p.umin + p.v.z * p.vmax,
                p.z0 + p.u.z * p.umax + p.v.z * p.vmax)).min().orElseThrow();
    }

    private static double maxZ(org.dynmap.utils.PatchDefinition[] patches) {
        return java.util.Arrays.stream(patches).flatMapToDouble(p -> java.util.stream.DoubleStream.of(
                p.z0 + p.u.z * p.umin + p.v.z * p.vmin,
                p.z0 + p.u.z * p.umax + p.v.z * p.vmin,
                p.z0 + p.u.z * p.umin + p.v.z * p.vmax,
                p.z0 + p.u.z * p.umax + p.v.z * p.vmax)).max().orElseThrow();
    }
}
