package org.dynmap.fabric;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.MinecraftServer;
import org.dynmap.DynmapCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class FabricTpsTest {
    private final DynmapPlugin previous = DynmapPlugin.plugin;

    @AfterEach
    void restorePlugin() {
        DynmapPlugin.plugin = previous;
    }

    @Test
    void coldStartSeedsAverageForTwentyTicksPerSecond() {
        assertEquals(50_000_000L, new DynmapPlugin().avgticklen);
    }

    @Test
    void reloadPreservesMeasuredTickDuration() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        MinecraftServer server = mock(MinecraftServer.class, RETURNS_DEEP_STUBS);
        DynmapPlugin plugin = spy(new DynmapPlugin());
        plugin.core = mock(DynmapCore.class);
        when(plugin.core.enableCore(null)).thenReturn(true);
        when(plugin.core.getSnapShotCacheSize()).thenReturn(32);

        // Skip platform setup and global event registration, but run the real onStart().
        doNothing().when(plugin).initializeBlockStates();
        doNothing().when(plugin).onDisable();
        doNothing().when(plugin).onEnable();
        plugin.serverStart(server);
        for (String name : new String[]{"configurationInitialized", "blockEventsRegistered"}) {
            var field = DynmapPlugin.class.getDeclaredField(name);
            field.setAccessible(true);
            field.setBoolean(plugin, true);
        }
        plugin.avgticklen = 100_000_000L;

        new FabricServer(plugin, server).reload();

        assertEquals(20.0, plugin.tps);
        assertEquals(100_000_000L, plugin.avgticklen);
    }
}
