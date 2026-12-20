package org.dynmap.fabric;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.tags.BlockTags;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.Registry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.resources.Identifier;
import net.minecraft.core.IdMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.dynmap.*;
import org.dynmap.common.BiomeMap;
import org.dynmap.common.DynmapCommandSender;
import org.dynmap.common.DynmapListenerManager;
import org.dynmap.common.DynmapPlayer;
import org.dynmap.common.chunk.GenericChunkCache;
import org.dynmap.fabric.command.DmapCommand;
import org.dynmap.fabric.command.DmarkerCommand;
import org.dynmap.fabric.command.DynmapCommand;
import org.dynmap.fabric.command.DynmapExpCommand;
import org.dynmap.fabric.event.BlockEvents;
import org.dynmap.fabric.event.CustomServerChunkEvents;
import org.dynmap.fabric.event.PlayerEvents;
import org.dynmap.fabric.mixin.BiomeEffectsAccessor;
import org.dynmap.fabric.permissions.*;
import org.dynmap.permissions.PermissionsHandler;
import org.dynmap.renderer.DynmapBlockState;
import org.dynmap.resources.MinecraftClientResources;

import java.io.File;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.regex.Pattern;


public class DynmapPlugin {
    // FIXME: Fix package-private fields after splitting is done
    DynmapCore core;
    private PermissionProvider permissions;
    private boolean core_enabled;
    private boolean configurationInitialized;
    public GenericChunkCache sscache;
    public PlayerList playerList;
    MapManager mapManager;
    /**
     * Server is set when running and unset at shutdown.
     */
    private net.minecraft.server.MinecraftServer server;
    public static DynmapPlugin plugin;
    ChatHandler chathandler;
    private HashMap<String, Integer> sortWeights = new HashMap<String, Integer>();
    private HashMap<String, FabricWorld> worlds = new HashMap<String, FabricWorld>();
    private LevelAccessor last_world;
    private FabricWorld last_fworld;
    private Map<String, FabricPlayer> players = new HashMap<String, FabricPlayer>();
    private FabricServer fserver;
    // TPS calculator
    double tps;
    long lasttick;
    long avgticklen = 50_000_000L;
    // Per tick limit, in nsec
    long perTickLimit = (50000000); // 50 ms
    private boolean useSaveFolder = true;

    private static final String[] TRIGGER_DEFAULTS = {"blockupdate", "chunkpopulate", "chunkgenerated"};

    static final Pattern patternControlCode = Pattern.compile("(?i)\\u00A7[0-9A-FK-OR]");

    DynmapPlugin() {
        plugin = this;
    }

    int getSortWeight(String name) {
        return sortWeights.getOrDefault(name, 0);
    }

    void setSortWeight(String name, int wt) {
        sortWeights.put(name, wt);
    }

    void dropSortWeight(String name) {
        sortWeights.remove(name);
    }

    public static class BlockUpdateRec {
        LevelAccessor w;
        String wid;
        int x, y, z;
    }

    ConcurrentLinkedQueue<BlockUpdateRec> blockupdatequeue = new ConcurrentLinkedQueue<BlockUpdateRec>();

    public static DynmapBlockState[] stateByID;

    // Minecraft 26.4.1's FluidRenderer uses isSolid() for neighboring block heights.
    @SuppressWarnings("deprecation")
    private static boolean isLegacySolid(BlockState state) {
        return state.isSolid();
    }

    /**
     * Initialize block states (org.dynmap.blockstate.DynmapBlockState)
     */
    public void initializeBlockStates() {
        stateByID = new DynmapBlockState[512 * 32];    // Simple map - scale as needed
        Arrays.fill(stateByID, DynmapBlockState.AIR); // Default to air

        IdMap<BlockState> bsids = Block.BLOCK_STATE_REGISTRY;

    	DynmapBlockState.Builder bld = new DynmapBlockState.Builder();
        for (Block b : BuiltInRegistries.BLOCK) {
            Identifier ui = BuiltInRegistries.BLOCK.getKey(b);
            if (ui == null) {
                continue;
            }
            String bn = ui.getNamespace() + ":" + ui.getPath();
            // Only do defined names, and not "air"
            if (!bn.equals(DynmapBlockState.AIR_BLOCK)) {
                DynmapBlockState basebs = null;
                int stateIndex = 0;
                // Build the vanilla default state first so it becomes the
                // DynmapBlockState base state. The 26.3 chunk palette format
                // serializes default states without any property data, so the
                // base state must match Block.defaultBlockState() (for example
                // grass_block: snowy=false), not the first possible state.
                List<BlockState> ordered = new ArrayList<>();
                ordered.add(b.defaultBlockState());
                for (BlockState bs : b.getStateDefinition().getPossibleStates()) {
                    if (!ordered.contains(bs)) {
                        ordered.add(bs);
                    }
                }
                for (BlockState bs : ordered) {
                    int idx = bsids.getId(bs);
                    if (idx < 0) {
                        continue;
                    }
                    if (idx >= stateByID.length) {
                        int plen = stateByID.length;
                        stateByID = Arrays.copyOf(stateByID, Math.max(idx + 1, idx * 11 / 10));
                        Arrays.fill(stateByID, plen, stateByID.length, DynmapBlockState.AIR);
                    }
                String statename = "";
                for (net.minecraft.world.level.block.state.properties.Property<?> p : bs.getProperties()) {
                    if (statename.length() > 0) {
                        statename += ",";
                    }
                    statename += p.getName() + "=" + p.value(bs).valueName();
                }
                int lightAtten = bs.getLightDampening();
                // Fill in base attributes
                bld.setBaseState(basebs).setStateIndex(stateIndex).setBlockName(bn).setStateName(statename).setLegacyBlockID(idx).setAttenuatesLight(lightAtten);
                bld.setMaterial(bs.getSounds()
                        .map(soundKey -> soundKey.identifier().toString())
                        .orElse(""));
				if (isLegacySolid(bs)) { bld.setSolid(); }
				if (bs.isAir()) { bld.setAir(); }
				if (bs.is(BlockTags.LOGS)) { bld.setLog(); }
				if (bs.is(BlockTags.LEAVES)) { bld.setLeaves(); }
				if ((!bs.getFluidState().isEmpty()) && !(bs.getBlock() instanceof LiquidBlock)) {
					bld.setWaterlogged();
				}
                DynmapBlockState dbs = bld.build(); // Build state
                stateByID[idx] = dbs;
                if (basebs == null) { basebs = dbs; }
                    stateIndex++;
                }
            }
        }
//        for (int gidx = 0; gidx < DynmapBlockState.getGlobalIndexMax(); gidx++) {
//            DynmapBlockState bs = DynmapBlockState.getStateByGlobalIndex(gidx);
//            Log.info(gidx + ":" + bs.toString() + ", gidx=" + bs.globalStateIndex + ", sidx=" + bs.stateIndex);
//        }
    }

    public static final Item getItemByID(int id) {
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.byId(id);
    }

    FabricPlayer getOrAddPlayer(ServerPlayer player) {
        String name = player.getName().getString();
        FabricPlayer fp = players.get(name);
        if (fp != null) {
            fp.player = player;
        } else {
            fp = new FabricPlayer(this, player);
            players.put(name, fp);
        }
        return fp;
    }

    static class ChatMessage {
        String message;
        ServerPlayer sender;
    }

    ConcurrentLinkedQueue<ChatMessage> msgqueue = new ConcurrentLinkedQueue<ChatMessage>();

    public static class ChatHandler {
        private final DynmapPlugin plugin;

        ChatHandler(DynmapPlugin plugin) {
            this.plugin = plugin;
        }

        public void handleChat(ServerPlayer player, String message) {
            if (!message.startsWith("/")) {
                ChatMessage cm = new ChatMessage();
                cm.message = message;
                cm.sender = player;
                plugin.msgqueue.add(cm);
            }
        }
    }

    public FabricServer getFabricServer() {
        return fserver;
    }

    void serverStart(MinecraftServer server) {
        if (this.server == server) {
            return;
        }
        // Set the server so we don't NPE during setup
        this.server = server;
        this.onEnable();
    }

    void serverStarted(MinecraftServer server) {
        if (this.server != server || core_enabled) {
            return;
        }
        this.onStart();
        if (core_enabled) {
            core.serverStarted();
        }
    }

    void serverStop(MinecraftServer server) {
        if (this.server != server) {
            return;
        }
        this.onDisable();
        this.server = null;
    }

    void serverTick(MinecraftServer server) {
        if (this.server == server && core_enabled && fserver != null) {
            fserver.tickEvent(server);
        }
    }

    public boolean isOp(String player) {
        String[] ops = server.getPlayerList().getOpNames();

        for (String op : ops) {
            if (op.equalsIgnoreCase(player)) {
                return true;
            }
        }

        // TODO: Consider whether cheats are enabled for integrated server
        return server.isSingleplayer() && server.getPlayerList().isOp(net.minecraft.server.players.NameAndId.createOffline(player));
    }

    boolean hasPerm(Player psender, String permission) {
        PermissionsHandler ph = PermissionsHandler.getHandler();
        if ((ph != null) && (psender != null) && ph.hasPermission(psender.getName().getString(), permission)) {
            return true;
        }
        return permissions.has(psender, permission);
    }

    boolean hasPermNode(Player psender, String permission) {
        PermissionsHandler ph = PermissionsHandler.getHandler();
        if ((ph != null) && (psender != null) && ph.hasPermissionNode(psender.getName().getString(), permission)) {
            return true;
        }
        return permissions.hasPermissionNode(psender, permission);
    }

    Set<String> hasOfflinePermissions(String player, Set<String> perms) {
        Set<String> rslt = null;
        PermissionsHandler ph = PermissionsHandler.getHandler();
        if (ph != null) {
            rslt = ph.hasOfflinePermissions(player, perms);
        }
        Set<String> rslt2 = permissions.hasOfflinePermissions(player, perms);
        if ((rslt != null) && (rslt2 != null)) {
            Set<String> newrslt = new HashSet<String>(rslt);
            newrslt.addAll(rslt2);
            rslt = newrslt;
        } else if (rslt2 != null) {
            rslt = rslt2;
        }
        return rslt;
    }

    boolean hasOfflinePermission(String player, String perm) {
        PermissionsHandler ph = PermissionsHandler.getHandler();
        if (ph != null) {
            if (ph.hasOfflinePermission(player, perm)) {
                return true;
            }
        }
        return permissions.hasOfflinePermission(player, perm);
    }

    void setChatHandler(ChatHandler chatHandler) {
        plugin.chathandler = chatHandler;
    }

    public class TexturesPayload {
        public long timestamp;
        public String profileId;
        public String profileName;
        public boolean isPublic;
        public Map<String, ProfileTexture> textures;

    }

    public class ProfileTexture {
        public String url;
    }

    public void loadExtraBiomes(String mcver) {
        int cnt = 0;
        Registry<Biome> biomeRegistry = getFabricServer().getBiomeRegistry();
        Biome[] list = getFabricServer().getBiomeList(biomeRegistry);

        for (int i = 0; i < list.length; i++) {
            Biome bb = list[i];
            if (bb != null) {
                Identifier biomeId = biomeRegistry.getKey(bb);
                String id = biomeId.getPath();
                String rl = biomeId.toString();
                float tmp = bb.climateSettings.temperature(), hum = bb.climateSettings.downfall();
                int watermult = bb.getWaterColor();
                Log.verboseinfo("biome[" + i + "]: hum=" + hum + ", tmp=" + tmp + ", mult=" + Integer.toHexString(watermult));

                BiomeMap bmap = BiomeMap.NULL;
                if (rl != null) {	// If resource location, lookup by this
                	bmap = BiomeMap.byBiomeResourceLocation(rl);
                }
                else {
                	bmap = BiomeMap.byBiomeID(i);
                }
                if (bmap.isDefault() || (bmap == BiomeMap.NULL)) {
                    bmap = new BiomeMap((rl != null) ? BiomeMap.NO_INDEX : i, id, tmp, hum, rl);
                    Log.verboseinfo("Add custom biome [" + bmap.toString() + "] (" + i + ")");
                    cnt++;
                }
                else {
                    bmap.setTemperature(tmp);
                    bmap.setRainfall(hum);
                }
                if (watermult != -1) {
                    bmap.setWaterColorMultiplier(watermult);
                    Log.verboseinfo("Set watercolormult for " + bmap.toString() + " (" + i + ") to " + Integer.toHexString(watermult));
                }
                // Extract vanilla color effects into core data - render pipeline stays platform-independent
                BiomeSpecialEffects fx = bb.getSpecialEffects();
                fx.grassColorOverride().ifPresent(bmap::setGrassColorOverride);
                bmap.setDryFoliageColorOverride(fx.dryFoliageColorOverride().orElse(-1));
                fx.foliageColorOverride().ifPresent(bmap::setFoliageColorOverride);
                bmap.setGrassColorModifier(fx.grassColorModifier().getSerializedName());
            }
        }
        if (cnt > 0)
            Log.info("Added " + cnt + " custom biome mappings");
    }

    private String[] getBiomeNames() {
        Registry<Biome> biomeRegistry = getFabricServer().getBiomeRegistry();
        Biome[] list = getFabricServer().getBiomeList(biomeRegistry);
        String[] lst = new String[list.length];
        for (int i = 0; i < list.length; i++) {
            Biome bb = list[i];
            if (bb != null) {
                lst[i] = biomeRegistry.getKey(bb).getPath();
            }
        }
        return lst;
    }

    public void onEnable() {
        configurationInitialized = false;
        // Reload also needs fresh queues; futures from the previous session stay cancelled.
        this.fserver = new FabricServer(this, server);
        /* Get MC version */
        String mcver = SharedConstants.getCurrentVersion().id();

        /* Load extra biomes */
        loadExtraBiomes(mcver);
        /* Set up player login/quit event handler */
        registerPlayerLoginListener();

        /* Initialize permissions handler */
        if (FabricLoader.getInstance().isModLoaded("luckperms")) {
            Log.info("Using luckperms for access control");
            permissions = new LuckPermissions(server::isSameThread);
        }
        else {
            PermissionProvider fallback = FilePermissions.create();
            if (fallback == null) {
                fallback = new OpPermissions(new String[]{"webchat", "marker.icons", "marker.list", "webregister", "stats", "hide.self", "show.self"});
            }
            permissions = new FabricPermissions(fallback);
            Log.info("Using Fabric API permissions with file/OP fallback");
        }
        /* Get and initialize data folder */
        File dataDirectory = DynmapMod.DATA_DIRECTORY;

        if (!dataDirectory.exists()) {
            dataDirectory.mkdirs();
        }

        /* Instantiate core */
        if (core == null) {
            core = new DynmapCore();
        }

        /* Inject dependencies */
        core.setPluginJarFile(DynmapMod.jarfile);
        core.setPluginVersion(DynmapMod.ver);
        core.setMinecraftVersion(mcver);
        try {
            core.setMinecraftResourceVersion(MinecraftClientResources.configuredVersion());
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("Cannot determine Minecraft resource version", exception);
        }
        core.setDataFolder(dataDirectory);
        core.setServer(fserver);
        core.setMinecraftResourceProvider(new FabricMinecraftResources());
        core.setTriggerDefault(TRIGGER_DEFAULTS);
        core.setBiomeNames(getBiomeNames());

        if (!core.initConfiguration(null)) {
            return;
        }
        File standaloneDirectory = new File(core.getFile(core.getWebPath()), "standalone");
        if (!standaloneDirectory.exists() && !standaloneDirectory.mkdirs()) {
            Log.severe("Unable to create AirMap standalone folder: " + standaloneDirectory.getAbsolutePath());
            return;
        }
        // Extract default permission example, if needed
        File filepermexample = new File(core.getDataFolder(), "permissions.yml.example");
        core.createDefaultFileFromResource("/permissions.yml.example", filepermexample);

        configurationInitialized = true;
        DynmapCommonAPIListener.apiInitialized(core);
    }

    private DynmapCommand dynmapCmd;
    private DmapCommand dmapCmd;
    private DmarkerCommand dmarkerCmd;
    private DynmapExpCommand dynmapexpCmd;

    public void registerCommands(CommandDispatcher<CommandSourceStack> cd) {
        dynmapCmd = new DynmapCommand(this);
        dmapCmd = new DmapCommand(this);
        dmarkerCmd = new DmarkerCommand(this);
        dynmapexpCmd = new DynmapExpCommand(this);
        dynmapCmd.register(cd);
        dmapCmd.register(cd);
        dmarkerCmd.register(cd);
        dynmapexpCmd.register(cd);

        Log.info("Register commands");
    }

    public void onStart() {
        if (!configurationInitialized) {
            return;
        }
        initializeBlockStates();
        /* Enable core */
        if (!core.enableCore(null)) {
            return;
        }
        core_enabled = true;
        // Local dev builds can intentionally be ahead of official releases.
        // Do not call the upstream version endpoint on startup.
        // Get per tick time limit
        perTickLimit = core.getMaxTickUseMS() * 1000000;
        // Prep TPS
        lasttick = System.nanoTime();
        tps = 20.0;

        playerList = core.playerList;
        sscache = new GenericChunkCache(core.getSnapShotCacheSize(), core.useSoftRefInSnapShotCache());
        /* Get map manager from core */
        mapManager = core.getMapManager();

        /* Minecraft's registry is authoritative for currently loaded dimensions. */
        for (ServerLevel level : server.getAllLevels()) {
            FabricWorld world = getLevel(level);
            worlds.put(world.getName(), world);
        }

        /* Load saved world definitions */
        loadLevels();

        for (FabricWorld w : worlds.values()) {
            if (core.processWorldLoad(w)) {   /* Have core process load first - fire event listeners if good load after */
                if (w.isLoaded()) {
                    core.listenerManager.processWorldEvent(DynmapListenerManager.EventType.WORLD_LOAD, w);
                }
            }
        }
        core.updateConfigHashcode();

        /* Register our update trigger events */
        registerEvents();
        Log.info("Register events");

        //DynmapCommonAPIListener.apiInitialized(core);

        Log.info("Enabled");
    }

    public void onDisable() {
        if (core != null && core.getMapManager() != null) core.getMapManager().beginShutdown();
        // Release worker futures before callbacks, world saving or core executor joins.
        if (fserver != null) fserver.clearTaskQueue();
        DynmapCommonAPIListener.apiTerminated();

        //if (metrics != null) {
        //	metrics.stop();
        //	metrics = null;
        //}
        /* Save worlds */
        if (core != null && core.getMapManager() != null) {
            saveLevels();
        }

        /* Disable core */
        if (core != null) {
            core.disableCore();
        }
        core_enabled = false;
        configurationInitialized = false;

        if (sscache != null) {
            sscache.cleanup();
            sscache = null;
        }

        Log.info("Disabled");
    }

    private DynmapCommandSender getCommandSender(CommandSourceStack commandSource) {
        if (commandSource.getEntity() instanceof ServerPlayer player) {
            // FIXME: New Player? Why not query the current player list.
            return new FabricPlayer(this, player);
        }

        return new FabricCommandSender(commandSource);
    }

    public void handleCommand(CommandSourceStack commandSource, String cmd, String[] args) throws CommandSyntaxException {
        core.processCommand(getCommandSender(commandSource), coreCommandName(cmd), cmd, args);
    }

    public List<String> getTabCompletions(CommandSourceStack commandSource, String cmd, String[] args) {
        return core.getTabCompletions(getCommandSender(commandSource), coreCommandName(cmd), args);
    }

    static String coreCommandName(String cmd) {
        return "airmap".equalsIgnoreCase(cmd) ? "dynmap" : cmd;
    }

    public class PlayerTracker {
        public void onPlayerLogin(ServerPlayer player) {
            if (!core_enabled) return;
            final DynmapPlayer dp = getOrAddPlayer(player);
            /* This event can be called from off server thread, so push processing there */
            core.getServer().scheduleServerTask(new Runnable() {
                public void run() {
                    core.listenerManager.processPlayerEvent(DynmapListenerManager.EventType.PLAYER_JOIN, dp);
                }
            }, 2);
        }

        public void onPlayerLogout(ServerPlayer player) {
            if (!core_enabled) return;
            final DynmapPlayer dp = getOrAddPlayer(player);
            final String name = player.getName().getString();
            /* This event can be called from off server thread, so push processing there */
            core.getServer().scheduleServerTask(new Runnable() {
                public void run() {
                    core.listenerManager.processPlayerEvent(DynmapListenerManager.EventType.PLAYER_QUIT, dp);
                    players.remove(name);
                }
            }, 0);
        }

        public void onPlayerChangedDimension(ServerPlayer player) {
            if (!core_enabled) return;
            getOrAddPlayer(player);    // Freshen player object reference
        }

        public void onPlayerRespawn(ServerPlayer player) {
            if (!core_enabled) return;
            getOrAddPlayer(player);    // Freshen player object reference
        }
    }

    private PlayerTracker playerTracker = null;

    private void registerPlayerLoginListener() {
        if (playerTracker == null) {
            playerTracker = new PlayerTracker();
            PlayerEvents.PLAYER_LOGGED_IN.register(player -> playerTracker.onPlayerLogin(player));
            PlayerEvents.PLAYER_LOGGED_OUT.register(player -> playerTracker.onPlayerLogout(player));
            PlayerEvents.PLAYER_CHANGED_DIMENSION.register(player -> playerTracker.onPlayerChangedDimension(player));
            PlayerEvents.PLAYER_RESPAWN.register(player -> playerTracker.onPlayerRespawn(player));
        }
    }

    public class LevelTracker {
        public void handleLevelLoad(MinecraftServer server, ServerLevel world) {
            if (!core_enabled) return;

            final FabricWorld fw = getLevel(world);
            // This event can be called from off server thread, so push processing there
            core.getServer().scheduleServerTask(new Runnable() {
                public void run() {
                    if (core.processWorldLoad(fw))    // Have core process load first - fire event listeners if good load after
                        core.listenerManager.processWorldEvent(DynmapListenerManager.EventType.WORLD_LOAD, fw);
                }
            }, 0);
        }

        public void handleLevelUnload(MinecraftServer server, ServerLevel world) {
            if (!core_enabled) return;

            final FabricWorld fw = getLevel(world);
            if (fw != null) {
                // This event can be called from off server thread, so push processing there
                core.getServer().scheduleServerTask(new Runnable() {
                    public void run() {
                        core.listenerManager.processWorldEvent(DynmapListenerManager.EventType.WORLD_UNLOAD, fw);
                        core.processWorldUnload(fw);
                    }
                }, 0);
                // Set world unloaded (needs to be immediate, since it may be invalid after event)
                fw.setWorldUnloaded();
                // Clean up tracker
                //LevelUpdateTracker wut = updateTrackers.remove(fw.getName());
                //if(wut != null) wut.world = null;
            }
        }

        public void handleChunkGenerate(ServerLevel world, ChunkAccess chunk) {
            if (!onchunkgenerate) return;

            FabricWorld fw = getLevel(world, false);
            ChunkPos chunkPos = chunk.getPos();

			int ymax = Integer.MIN_VALUE;
			int ymin = Integer.MAX_VALUE;
            LevelChunkSection[] sections = chunk.getSections();
            for (int i = 0; i < sections.length; i++) {
                if ((sections[i] != null) && (!sections[i].hasOnlyAir())) {
					int sy = chunk.getMinY() + i * 16 /* Mojmap: SECTION_HEIGHT */;
					if (sy < ymin) ymin = sy;
					if ((sy+16) > ymax) ymax = sy + 16;
                }
            }
            if (ymax != Integer.MIN_VALUE) {
                mapManager.touchVolume(fw.getName(),
                        chunkPos.getMinBlockX(), ymin, chunkPos.getMinBlockZ(),
                        chunkPos.getMaxBlockX(), ymax, chunkPos.getMaxBlockZ(),
                        "chunkgenerate");
                //Log.info("New generated chunk detected at %s[%s]".formatted(fw.getName(), chunkPos.getStartPos()));
            }
        }

        public void handleBlockEvent(Level world, BlockPos pos) {
            if (!core_enabled) return;
            if (!(world instanceof ServerLevel)) return;

            BlockUpdateRec r = new BlockUpdateRec();
            r.w = world;
            FabricWorld fw = getLevel(world, false);
            if (fw == null) return;
            r.wid = fw.getName();
            invalidateSnapshot(r.wid, pos.getX(), pos.getY(), pos.getZ());
            if (!onblockchange) return;
            r.x = pos.getX();
            r.y = pos.getY();
            r.z = pos.getZ();
            blockupdatequeue.add(r);
        }
    }

    private LevelTracker worldTracker = null;
    private boolean blockEventsRegistered;
    private boolean onblockchange = false;
    private boolean onchunkpopulate = false;
    private boolean onchunkgenerate = false;
    boolean onblockchange_with_id = false;

    private void registerEvents() {
        // To trigger rendering.
        onblockchange = core.isTrigger("blockupdate");
        onchunkpopulate = core.isTrigger("chunkpopulate");
        onchunkgenerate = core.isTrigger("chunkgenerated") || core.isTrigger("chunkgenerate");
        onblockchange_with_id = core.isTrigger("blockupdate-with-id");
        if (onblockchange_with_id)
            onblockchange = true;
        if (worldTracker == null)
            worldTracker = new LevelTracker();
        if (onchunkpopulate || onchunkgenerate) {
            CustomServerChunkEvents.CHUNK_GENERATE.register((world, chunk) -> worldTracker.handleChunkGenerate(world, chunk));
        }
        // Explicit full renders need fresh cache data even when update rendering is disabled.
        if (!blockEventsRegistered) {
            BlockEvents.BLOCK_EVENT.register((world, pos) -> worldTracker.handleBlockEvent(world, pos));
            blockEventsRegistered = true;
        }
    }

    void invalidateSnapshot(String world, int x, int y, int z) {
        GenericChunkCache cache = sscache;
        if (cache != null) cache.invalidateSnapshot(world, x, y, z);
    }

    FabricWorld getLevelByName(String name) {
        FabricWorld world = worlds.get(name);
        if (world != null) {
            return world;
        }
        for (FabricWorld candidate : worlds.values()) {
            if (candidate.getWorldAliases().contains(name)) {
                return candidate;
            }
        }
        return null;
    }

    FabricWorld getLevel(Level w) {
        return getLevel(w, true);
    }

    private FabricWorld getLevel(Level w, boolean add_if_not_found) {
        if (last_world == w) {
            return last_fworld;
        }
        String wname = FabricWorld.getLevelName(w);

        for (FabricWorld fw : worlds.values()) {
            if (fw.getRawName().equals(wname)) {
                last_world = w;
                last_fworld = fw;
                if (!fw.isLoaded()) {
                    fw.setLevelLoaded(w);
                }
                fw.updateLevel(w);
                return fw;
            }
        }
        FabricWorld fw = null;
        if (add_if_not_found) {
            /* Add to list if not found */
            fw = new FabricWorld(this, w);
            worlds.put(fw.getName(), fw);
        }
        last_world = w;
        last_fworld = fw;
        return fw;
    }

    private void saveLevels() {
        File f = new File(core.getDataFolder(), FabricWorld.SAVED_WORLDS_FILE);
        ConfigurationNode cn = new ConfigurationNode(f);
        ArrayList<HashMap<String, Object>> lst = new ArrayList<HashMap<String, Object>>();
        for (DynmapWorld fw : core.mapManager.getWorlds()) {
            HashMap<String, Object> vals = new HashMap<String, Object>();
            vals.put("name", fw.getRawName());
            vals.put("height", fw.worldheight);
            vals.put("miny", fw.minY);
            vals.put("sealevel", fw.sealevel);
            vals.put("nether", fw.isNether());
            vals.put("the_end", ((FabricWorld) fw).isTheEnd());
            vals.put("title", fw.getTitle());
            lst.add(vals);
        }
        cn.put("worlds", lst);
        cn.put("useSaveFolderAsName", useSaveFolder);
        cn.put("maxLevelHeight", FabricWorld.getMaxLevelHeight());

        cn.save();
    }

    private void loadLevels() {
        File f = new File(core.getDataFolder(), FabricWorld.SAVED_WORLDS_FILE);
        if (f.canRead() == false) {
            useSaveFolder = true;
            return;
        }
        ConfigurationNode cn = new ConfigurationNode(f);
        cn.load();
        // If defined, use maxLevelHeight
        FabricWorld.setMaxLevelHeight(cn.getInteger("maxLevelHeight", 256));

        // If setting defined, use it
        if (cn.containsKey("useSaveFolderAsName")) {
            useSaveFolder = cn.getBoolean("useSaveFolderAsName", useSaveFolder);
        }
        List<Map<String, Object>> lst = cn.getMapList("worlds");
        if (lst == null) {
            Log.warning(String.format("Discarding bad %s", FabricWorld.SAVED_WORLDS_FILE));
            return;
        }

        for (Map<String, Object> world : lst) {
            try {
                String name = (String) world.get("name");
                int height = (Integer) world.get("height");
                Integer miny = (Integer) world.get("miny");
                int sealevel = (Integer) world.get("sealevel");
                boolean nether = (Boolean) world.get("nether");
                boolean theend = (Boolean) world.get("the_end");
                String title = (String) world.get("title");
                if (name != null) {
                    if (getLevelByName(name) != null) {
                        continue;
                    }
                    FabricWorld fw = new FabricWorld(this, name, height, sealevel, nether, theend, title, (miny != null) ? miny : 0);
                    fw.setWorldUnloaded();
                    core.processWorldLoad(fw);
                    worlds.put(fw.getName(), fw);
                }
            } catch (Exception x) {
                Log.warning(String.format("Unable to load saved worlds from %s", FabricWorld.SAVED_WORLDS_FILE));
                return;
            }
        }
    }
}
