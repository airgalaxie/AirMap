package org.dynmap;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.dynmap.MapType.ImageEncoding;
import org.dynmap.common.BiomeMap;
import org.dynmap.common.DynmapCommandSender;
import org.dynmap.common.DynmapListenerManager;
import org.dynmap.common.DynmapListenerManager.EventType;
import org.dynmap.common.DynmapPlayer;
import org.dynmap.common.DynmapServerInterface;
import org.dynmap.debug.Debug;
import org.dynmap.debug.Debugger;
import org.dynmap.exporter.DynmapExpCommands;
import org.dynmap.hdmap.HDBlockModels;
import org.dynmap.hdmap.HDBlockStateTextureMap;
import org.dynmap.hdmap.TexturePack;
import org.dynmap.markers.MarkerAPI;
import org.dynmap.markers.impl.MarkerAPIImpl;
import org.dynmap.resources.MinecraftResourceProvider;
import org.dynmap.resources.LayeredMinecraftResourceProvider;
import org.dynmap.resources.MinecraftClientResources;
import org.dynmap.renderer.DynmapBlockState;
import org.dynmap.storage.MapStorage;
import org.dynmap.storage.filetree.FileTreeMapStorage;
import org.dynmap.storage.mysql.MySQLMapStorage;
import org.dynmap.storage.mssql.MicrosoftSQLMapStorage;
import org.dynmap.storage.mariadb.MariaDBMapStorage;
import org.dynmap.storage.sqllte.SQLiteMapStorage;
import org.dynmap.utils.BlockStep;
import org.dynmap.utils.BufferOutputStream;
import org.dynmap.utils.ImageIOManager;
import org.dynmap.web.StaticFileWebServer;
import org.yaml.snakeyaml.Yaml;

public class DynmapCore implements DynmapCommonAPI {
    private MinecraftResourceProvider platformMinecraftResources;
    private volatile MinecraftResourceProvider minecraftResources;
    private String minecraftResourceVersion;
    private boolean acceptMinecraftClientDownload;

    /** Supplies platform resources missing from the Core-managed vanilla client. */
    public synchronized void setMinecraftResourceProvider(MinecraftResourceProvider provider) {
        platformMinecraftResources = provider;
        minecraftResources = null;
    }
    public synchronized void setMinecraftResourceVersion(String version) {
        minecraftResourceVersion = version;
        minecraftResources = null;
    }
    public MinecraftResourceProvider getMinecraftResourceProvider() {
        MinecraftResourceProvider current = minecraftResources;
        if (current != null) return current;
        synchronized (this) {
            if (minecraftResources != null) return minecraftResources;
            try {
                String configuredVersion = MinecraftClientResources.configuredVersion();
                String resourceVersion = minecraftResourceVersion == null ? configuredVersion : minecraftResourceVersion;
                if (platformVersion != null && !platformVersion.equals(resourceVersion)
                        && !MinecraftClientResources.isSupportedPlatform(platformVersion)) {
                    throw new IllegalStateException("AirMap targets Minecraft " + resourceVersion + " but the platform reports " + platformVersion);
                }
                MinecraftResourceProvider vanilla = MinecraftClientResources.provision(
                        dataDirectory.toPath().resolve("minecraft-resources"), resourceVersion,
                        acceptMinecraftClientDownload);
                minecraftResources = platformMinecraftResources == null
                        ? vanilla
                        : new LayeredMinecraftResourceProvider(vanilla, platformMinecraftResources);
                return minecraftResources;
            } catch (IOException exception) {
                throw new IllegalStateException("Cannot provide Minecraft client resources", exception);
            }
        }
    }
    private static final String MAIN_CONFIGURATION_NAME = "configuration";
    private static final String MAIN_CONFIGURATION_FILE = MAIN_CONFIGURATION_NAME + ".yaml";
    private static final String LEGACY_MAIN_CONFIGURATION_FILE = MAIN_CONFIGURATION_NAME + ".txt";
    private static final String MAIN_WEB_INDEX_FILE = "index.html";
    private static final String MAIN_WEB_INDEX_PATH = "web/" + MAIN_WEB_INDEX_FILE;
    private static final Pattern SYSTEM_MODULE_DIRECTORY = Pattern.compile(
            "system-(?:[0-9a-f]{64}|[0-9]+(?:\\.[0-9]+){2,3}-(?:[0-9a-f]{7,40}|unknown)(?:-dirty-[0-9a-f]{8})?)");
    private static final String WEB_SCRIPT_MIGRATION_MARKER = ".airmap-js-migrated";
    private static final String WEB_OVERRIDE_CSS = "css/override.css";
    private static final Set<String> LEGACY_WEB_FILES = Set.of("config.js", "version.js");

    /**
     * Callbacks for core initialization - subclassed by platform plugins
     */
    public static abstract class EnableCoreCallbacks {
        /**
         * Called during enableCore to report that the main configuration is loaded
         */
        public abstract void configurationLoaded();
    }
    private File jarfile;
    private DynmapServerInterface server;
    private String version;
    private String dynmapCompatibilityVersion = "unknown";
    private String airMapVersion = "unknown";
    private String airMapBuild = "local";
    private String webAssetId = "";
    private String airMapRevision = "unknown";
    private String mariaDbDriverVersion = "unknown";
    private String platform = null;
    private String platformVersion = null;
    public MapManager mapManager = null;
    public PlayerList playerList;
    public ConfigurationNode configuration;
    public ConfigurationNode world_config;
    public ComponentManager componentManager = new ComponentManager();
    // The listener manager only stores this reference until listeners are added.
    @SuppressWarnings("this-escape")
    public DynmapListenerManager listenerManager = new DynmapListenerManager(this);
    public PlayerFaces playerfacemgr;
    public SkinUrlProvider skinUrlProvider;
    public Events events = new Events();
    public String deftemplatesuffix = "";
    private DynmapMapCommands dmapcmds = new DynmapMapCommands();
    private DynmapExpCommands dynmapexpcmds = new DynmapExpCommands();
    boolean bettergrass = false;
    boolean smoothlighting = false;
    private boolean ctmsupport = false;
    private boolean customcolorssupport = false;
    private String def_image_format = "png";
    private HashSet<String> enabledTriggers = new HashSet<String>();
    public boolean disable_chat_to_web = false;
    private List<String> sortPermissionNodes;
    private int perTickLimit = 50;   // 50 ms
    private boolean dumpMissing = false;
        
    private int     config_hashcode;    /* Used to signal changed web configuration (world changes, config update, etc) */
    private int fullrenderplayerlimit;  /* Number of online players that will cause fullrender processing to pause */
    private int updateplayerlimit;  /* Number of online players that will cause update processing to pause */
    private String publicURL;	// If set, public HRL for accessing dynmap (declared by administrator)
    private String noPermissionMsg;
    private boolean didfullpause;
    private boolean didupdatepause;
    private Map<String, LinkedList<String>> ids_by_ip = new HashMap<String, LinkedList<String>>();
    private boolean persist_ids_by_ip = false;
    private int snapshotcachesize;
    private boolean snapshotsoftref;
    private String[] biomenames = new String[0];
    private Map<String, Integer> blockmap = null;
    private Map<String, Integer> itemmap = null;

    // WEBP support
    private String cwebpPath;
    private String dwebpPath;
    private boolean did_cwebpPath_warn = false;
    private boolean did_dwebpPath_warn = false;
    
    public static boolean ignore_chunk_loads = false; /* Flag keep us from processing our own chunk loads */

    private MarkerAPIImpl   markerapi;
    
    private File dataDirectory;
    private File tilesDirectory;
    private File exportDirectory;
    private File importDirectory;
    private String plugin_ver;
    private MapStorage defaultStorage;
    
    // Read web path
    private String webpath;
    // And whether to disable web file update
    private boolean updatewebpathfiles = true;
    private StaticFileWebServer webServer;

    private String[] deftriggers = { };

    private final String CompConfigWiki = "https://github.com/webbukkit/dynmap/wiki/Component-Configuration";

    private final String[] defaultTemplates = {"vlowres", "lowres", "medres", "hires", "low_boost_hi",
            "hi_boost_vhi", "hi_boost_xhi"};
    /* Constructor for core */
    public DynmapCore() {
    }

    public void setSkinUrlProvider(SkinUrlProvider skinUrlProvider) {
        this.skinUrlProvider = skinUrlProvider;
    }
    
    /* Cleanup method */
    public void cleanup() {
        server = null;
        markerapi = null;
    }
    public void restartMarkerSaveJob(){
        this.markerapi.scheduleWriteJob();
    }
    // Set plugin jar file
    public void setPluginJarFile(File f) {
        jarfile = f;
    }
    // Get plugin jar file
    public File getPluginJarFile() {
        return jarfile;
    }
    /* Dependencies - need to be supplied by plugin wrapper */
    public void setPluginVersion(String pluginver, String platform) {
        this.plugin_ver = pluginver;
        this.platform = platform;
    }
    /* Default platform to forge... */
    public void setPluginVersion(String pluginver) {
        setPluginVersion(pluginver, "Forge");
    }
    public void setDataFolder(File dir) {
        dataDirectory = dir;
    }
    public final File getDataFolder() {
        return dataDirectory;
    }
    public final File getTilesFolder() {
        return tilesDirectory;
    }
    public final File getExportFolder() {
        return exportDirectory;
    }
    public final File getImportFolder() {
        return importDirectory;
    }
    public void setMinecraftVersion(String mcver) {
        this.platformVersion = mcver;
    }
    public void setServer(DynmapServerInterface srv) {
        server = srv;
    }
    public final DynmapServerInterface getServer() { return server; }
        
    public final void setBiomeNames(String[] names) {
        biomenames = names;
    }
    
    public boolean isWebPAvailable() {
        return ImageIOManager.hasNativeWebP() || (cwebpPath != null && dwebpPath != null);
    }

    public String getCWEBPPath() {
    	if ((cwebpPath == null) && (!did_cwebpPath_warn)) {
    		Log.severe("ERROR: trying to use WEBP without cwebp tool installed or cwebpPath set properly");
    		did_cwebpPath_warn = true;    		
    	}
    	return cwebpPath;
    }
    public String getDWEBPPath() {
    	if ((dwebpPath == null) && (!did_dwebpPath_warn)) {
    		Log.severe("ERROR: trying to use WEBP without dwebp tool installed or dwebpPath set properly");
    		did_dwebpPath_warn = true;    		
    	}
    	return dwebpPath;
    }

    public final String getBiomeName(int biomeid) {
        String n = null;
        if ((biomeid >= 0) && (biomeid < biomenames.length)) {
            n = biomenames[biomeid];
        }
        if(n == null) n = "biome" + biomeid;
        return n;
    }
    public final String[] getBiomeNames() {
        return biomenames;
    }

    public final MapManager getMapManager() {
        return mapManager;
    }
    
    public final void setTriggerDefault(String[] triggers) {
        deftriggers = triggers;
    }

    /* Add/Replace branches in configuration tree with contribution from a separate file */
    private void mergeConfigurationBranch(ConfigurationNode cfgnode, String branch, boolean replace_existing, boolean islist) {
        Object srcbranch = cfgnode.getObject(branch);
        if(srcbranch == null)
            return;
        /* See if top branch is in configuration - if not, just add whole thing */
        Object destbranch = configuration.getObject(branch);
        if(destbranch == null) {    /* Not found */
            configuration.put(branch, srcbranch);   /* Add new tree to configuration */
            return;
        }
        /* If list, merge by "name" attribute */
        if(islist) {
            List<ConfigurationNode> dest = configuration.getNodes(branch);
            List<ConfigurationNode> src = cfgnode.getNodes(branch);
            /* Go through new records : see what to do with each */
            for(ConfigurationNode node : src) {
                String name = node.getString("name", null);
                if(name == null) continue;
                /* Walk destination - see if match */
                boolean matched = false;
                for(ConfigurationNode dnode : dest) {
                    String dname = dnode.getString("name", null);
                    if(dname == null) continue;
                    if(dname.equals(name)) {    /* Match? */
                        if(replace_existing) {
                            dnode.clear();
                            dnode.putAll(node);
                        }
                        matched = true;
                        break;
                    }
                }
                /* If no match, add to end */
                if(!matched) {
                    dest.add(node);
                }
            }
            configuration.put(branch,dest);
        }
        /* If configuration node, merge by key */
        else {
            ConfigurationNode src = cfgnode.getNode(branch);
            ConfigurationNode dest = configuration.getNode(branch);
            for(String key : src.keySet()) {    /* Check each contribution */
                if(dest.containsKey(key)) { /* Exists? */
                    if(replace_existing) {  /* If replacing, do so */
                        dest.put(key, src.getObject(key));
                    }
                }
                else {  /* Else, always add if not there */
                    dest.put(key, src.getObject(key));
                }
            }
        }
    }
    /* Table of default templates - all are resources in dynmap.jar unnder templates/, and go in templates directory when needed */
    private static final String[] stdtemplates = { "normal", "nether", "normal-lowres",
        "nether-lowres", "normal-hires", "nether-hires",
        "normal-vlowres", "nether-vlowres", "the_end", "the_end-vlowres",
        "the_end-lowres", "the_end-hires",
        "normal-low_boost_hi", "normal-hi_boost_vhi", "normal-hi_boost_xhi",
        "nether-low_boost_hi", "nether-hi_boost_vhi", "nether-hi_boost_xhi",
        "the_end-low_boost_hi", "the_end-hi_boost_vhi", "the_end-hi_boost_xhi"
    };
    
    private static final String CUSTOM_PREFIX = "custom-";
    /* Load templates from template folder */
    void loadTemplates() {
        File templatedir = new File(dataDirectory, "templates");
        templatedir.mkdirs();
        /* First, prime the templates directory with default standard templates, if needed */
        for(String stdtemplate : stdtemplates) {
            File f = getYamlConfigurationFile(templatedir, stdtemplate);
            updateVersionUsingDefaultResource("/templates/" + stdtemplate + ".yaml", f);
        }
        /* Now process files */
        String[] templates = templatedir.list();
        if (templates == null) {
            return;
        }
        Set<String> templateNames = new TreeSet<String>();
        for (String tname : templates) {
            if (tname.endsWith(".yaml")) {
                templateNames.add(tname.substring(0, tname.length() - 5));
            }
            else if (tname.endsWith(".txt")) {
                templateNames.add(tname.substring(0, tname.length() - 4));
            }
        }
        /* Go through list - process all ones not starting with 'custom' first */
        for(String tname: templateNames) {
            if(!tname.startsWith(CUSTOM_PREFIX)) {
                File tf = getYamlConfigurationFile(templatedir, tname);
                ConfigurationNode cn = new ConfigurationNode(tf);
                cn.load();
                /* Supplement existing values (don't replace), since the main configuration is more custom than these */
                mergeConfigurationBranch(cn, "templates", false, false);
            }
        }
        /* Go through list again - this time do custom- ones */
        for(String tname: templateNames) {
            if(tname.startsWith(CUSTOM_PREFIX)) {
                File tf = getYamlConfigurationFile(templatedir, tname);
                ConfigurationNode cn = new ConfigurationNode(tf);
                cn.load();
                /* These are overrides - replace even main configuration content */
                mergeConfigurationBranch(cn, "templates", true, false);
            }
        }
    }

    public boolean enableCore() {
        boolean rslt = initConfiguration(null);
        if (rslt)
            rslt = enableCore(null);
        return rslt;
    }

    public boolean initConfiguration(EnableCoreCallbacks cb) {
        /* Start with clean events */
        events = new Events();
        
        /* Load plugin version info */
        loadVersion();
        
        /* Initialize main configuration if needed */
        File f = getYamlConfigurationFile(dataDirectory, MAIN_CONFIGURATION_NAME);
        if(!createDefaultFileFromResource("/" + MAIN_CONFIGURATION_FILE, f)) {
            return false;
        }
        
        updateDefaultConfigurationTemplate();

        /* Load main configuration */
        configuration = new ConfigurationNode(f);
        configuration.load();
        acceptMinecraftClientDownload = configuration.getBoolean("accept-minecraft-client-download", false);

        // Resolve consent and required client resources before starting storage,
        // web, renderer, or map-manager initialization.
        try {
            MinecraftResourceProvider resources = getMinecraftResourceProvider();
            BiomeMap.applyMinecraftColors(resources);
        } catch (IllegalStateException exception) {
            if (exception.getCause() instanceof MinecraftClientResources.DownloadNotPermittedException) {
                return false;
            }
            throw exception;
        }

        // Read web path
        webpath = configuration.getString("webpath", "web");
        // And whether to disable web file update
        updatewebpathfiles = configuration.getBoolean("update-webpath-files", true);

        /* Update bundled files before storage initialization (including JDBC drivers) */
        updateExtractedFiles();

        /* Prime the tiles directory */
        tilesDirectory = getFile(configuration.getString("tilespath", "web/tiles"));
        if (!tilesDirectory.isDirectory() && !tilesDirectory.mkdirs()) {
            Log.warning("Could not create directory for tiles ('" + tilesDirectory + "').");
        }
        // Prime the exports directory
        exportDirectory = getFile(configuration.getString("exportpath", "export"));
        if (!exportDirectory.isDirectory() && !exportDirectory.mkdirs()) {
            Log.warning("Could not create directory for exports ('" + exportDirectory + "').");
        }
        // Prime the imports directory
        importDirectory = getFile(configuration.getString("importpath", "import"));
        if (!importDirectory.isDirectory() && !importDirectory.mkdirs()) {
            Log.warning("Could not create directory for imports ('" + importDirectory + "').");
        }
        // Create default storage handler
        String storetype = configuration.getString("storage/type", "filetree");
        if (storetype.equals("filetree")) {
            defaultStorage = new FileTreeMapStorage();
        }
        else if (storetype.equals("sqlite")) {
            defaultStorage = new SQLiteMapStorage();
        }
        else if (storetype.equals("mysql")) {
            defaultStorage = new MySQLMapStorage();
        }
        else if (storetype.equals("mariadb")) {
            defaultStorage = new MariaDBMapStorage();
        }
        else if (storetype.equals("microsoftsql")) {
            defaultStorage = new MicrosoftSQLMapStorage();
        }
        else {
            Log.severe("Invalid storage type for map data: " + storetype);
            return false;
        }
        if (!defaultStorage.init(this)) {
            Log.severe("Map storage initialization failure");
            return false;
        }
        
        /* Register API with plugin, if needed */
        if(!markerAPIInitialized()) {
            MarkerAPIImpl api = MarkerAPIImpl.initializeMarkerAPI(this);
            this.registerMarkerAPI(api);
        }
        /* Call back to plugin to report that configuration is available */
        if(cb != null)
            cb.configurationLoaded();
        return true;
    }

    private String findExecutableOnPath(String fname) {
        String path = System.getenv("PATH");
        // Fast-fail if path is null.
        if (path == null)
            return null;

		for (String dirname : path.split(File.pathSeparator)) {
			File file = new File(dirname, fname);
			if (file.isFile() && file.canExecute()) {
				return file.getAbsolutePath();
			}
			file = new File(dirname, fname + ".exe");
			if (file.isFile() && file.canExecute()) {
				return file.getAbsolutePath();
			}
		}
		return null;
    }
    
    public boolean enableCore(EnableCoreCallbacks cb) {
        // If storage serves web files, extract and publsh them
        if (defaultStorage.needsStaticWebFiles()) {
        	updateStaticWebToStorage();
        }

        startWebServer();
        
        // Inject core instance
        ImageIOManager.core = this;
        // Check for webp support
    	cwebpPath = configuration.getString("cwebpPath", null);
    	dwebpPath = configuration.getString("dwebpPath", null);
    	if (cwebpPath == null) {
    		cwebpPath = findExecutableOnPath("cwebp");
    	}
    	if (dwebpPath == null) {
    		dwebpPath = findExecutableOnPath("dwebp");
    	}
    	if (cwebpPath != null) {
        	File file = new File(cwebpPath);
    		if (!file.isFile() || !file.canExecute()) {
    			cwebpPath = null;
    		}
    	}
    	if (dwebpPath != null) {
        	File file = new File(dwebpPath);
    		if (!file.isFile() || !file.canExecute()) {
    			dwebpPath = null;
    		}
    	}
        if ((cwebpPath == null) || (dwebpPath == null)) {
        	cwebpPath = dwebpPath = null;
        }
        /* Get default image format */
        def_image_format = configuration.getString("image-format", "png");
        MapType.ImageFormat fmt = MapType.ImageFormat.fromID(def_image_format);
        if ((fmt == null) || (fmt.enc == ImageEncoding.WEBP && !isWebPAvailable())) {
            Log.severe("Invalid image-format: " + def_image_format);
            def_image_format = "png";
            fmt = MapType.ImageFormat.fromID(def_image_format);
        }
        
        
        DynmapWorld.doInitialScan(configuration.getBoolean("initial-zoomout-validate", true));
        
        smoothlighting = configuration.getBoolean("smooth-lighting", false);
        ctmsupport = configuration.getBoolean("ctm-support", true);
        customcolorssupport = configuration.getBoolean("custom-colors-support", true);
        Log.verbose = configuration.getBoolean("verbose", true);
        deftemplatesuffix = configuration.getString("deftemplatesuffix", "");
        /* Get snapshot cache size */
        snapshotcachesize = configuration.getInteger("snapshotcachesize", 500);
        /* Get soft ref flag for cache (weak=false, soft=true) */
        snapshotsoftref = configuration.getBoolean("soft-ref-cache", true);
        /* Default better-grass */
        bettergrass = configuration.getBoolean("better-grass", false);
        /* Load full render processing player limit */
        fullrenderplayerlimit = configuration.getInteger("fullrenderplayerlimit", 0);
        /* Load update render processing player limit */
        updateplayerlimit = configuration.getInteger("updateplayerlimit", 0);
        /* Load sort permission nodes */
        sortPermissionNodes = configuration.getStrings("player-sort-permission-nodes", null);
        
        perTickLimit = configuration.getInteger("per-tick-time-limit", 50);
        if (perTickLimit < 5) perTickLimit = 5;
        
        dumpMissing = configuration.getBoolean("dump-missing-blocks", false);
        
        publicURL = configuration.getString("publicURL", "");

        /* Send this message if the player does not have permission to use the command */
        noPermissionMsg = configuration.getString("noPermissionMsg", "You don't have permission to use this command!");
        
        /* Load preupdate/postupdate commands */
        ImageIOManager.preUpdateCommand = configuration.getString("custom-commands/image-updates/preupdatecommand", "");
        ImageIOManager.postUpdateCommand = configuration.getString("custom-commands/image-updates/postupdatecommand", "");

        /* Get block and item maps */
        blockmap = server.getBlockUniqueIDMap();
        itemmap = server.getItemUniqueIDMap();
       
        // Finalize block state
        DynmapBlockState.finalizeBlockStates();
        /* Load block models */
        String webpTools = fmt.enc == ImageEncoding.WEBP && !ImageIOManager.hasNativeWebP()
                ? " (cwebp=" + cwebpPath + ", dwebp=" + dwebpPath + ")"
                : "";
        Log.info("Preparing Minecraft render resources from JSON models and PNG textures; default map output: "
                + def_image_format + webpTools);
        long renderResourcesStarted = System.nanoTime();
        try {
            HDBlockModels.loadModels(this, configuration);
        } catch (IllegalStateException exception) {
            if (exception.getCause() instanceof MinecraftClientResources.DownloadNotPermittedException) {
                return false;
            }
            throw exception;
        }
        double renderResourcesSeconds = Math.round((System.nanoTime() - renderResourcesStarted) / 100_000_000.0) / 10.0;
        Log.info("Minecraft render resources ready in " + renderResourcesSeconds + " seconds");
        
        /* Process worlds configuration as an override of existing values (since it is only user supplied values) */
        File f = getYamlConfigurationFile(dataDirectory, "worlds");
        if(!createDefaultFileFromResource("/worlds.yaml", f)) {
            return false;
        }
        world_config = new ConfigurationNode(f);
        world_config.load();

        /* Now, process templates */
        Log.verboseinfo("Loading templates...");
        loadTemplates();
        
        loadDebuggers();

        playerList = new PlayerList(getServer(), getFile("hiddenplayers.txt"), configuration);
        playerList.load();

        mapManager = new MapManager(this, configuration);
        mapManager.startRendering();

        if (markerapi != null) {
        	MarkerAPIImpl.completeInitializeMarkerAPI(markerapi);
        }
        
        playerfacemgr = new PlayerFaces(this);
        
        updateConfigHashcode(); /* Initialize/update config hashcode */

        enabledTriggers.clear();
        List<String> triggers = configuration.getStrings("render-triggers", new ArrayList<String>());
        if ((triggers != null) && (triggers.size() > 0)) 
        {
            for (Object trigger : triggers) {
                enabledTriggers.add((String) trigger);
            }
        }
        else {
            for (String def : deftriggers) {
                enabledTriggers.add(def);
            }
        }
        
        // Load components.
        for(Component component : configuration.<Component>createInstances("components", new Class<?>[] { DynmapCore.class }, new Object[] { this })) {
            componentManager.add(component);
        }
        Log.verboseinfo("Loaded " + componentManager.components.size() + " components.");

        if (!componentManager.isLoaded(JsonFileClientUpdateComponent.class)) {
            Log.warning("Using external server, but " + JsonFileClientUpdateComponent.class.toString() + " is DISABLED!");
            Log.warning("If the website is missing files or not loading/updating, this might be why.");
            Log.warning("For more info, read this: " + CompConfigWiki);
        }
        
        /* Add login/logoff listeners */
        listenerManager.addListener(EventType.PLAYER_JOIN, new DynmapListenerManager.PlayerEventListener() {
            @Override
            public void playerEvent(DynmapPlayer p) {
                playerJoined(p);
            }
        });
        listenerManager.addListener(EventType.PLAYER_QUIT, new DynmapListenerManager.PlayerEventListener() {
            @Override
            public void playerEvent(DynmapPlayer p) {
                playerQuit(p);
            }
        });
        
        /* Print product and compatibility version info */
        Log.info("AirMap " + airMapVersion);
        Log.info("Build " + airMapBuild);
        Log.info("Revision " + airMapRevision);
        Log.info("Dynmap compatibility API " + dynmapCompatibilityVersion);
        Log.info("Implementation versions: plugin=" + plugin_ver + ", core=" + version);

        events.<Object>trigger("initialized", null);
                
        if (configuration.getBoolean("dumpColorMaps", false)) {
        	dumpColorMap("standard.txt", "standard");
        	dumpColorMap("default.txt", "standard");
        	dumpColorMap("dokudark.txt", "dokudark.zip");
        	dumpColorMap("dokulight.txt", "dokulight.zip");
        	dumpColorMap("dokuhigh.txt", "dokuhigh.zip");
        	dumpColorMap("misa.txt", "misa.zip");
        	dumpColorMap("sphax.txt", "sphax.zip");
        	dumpColorMap("ovocean.txt", "ovocean.zip");
        	dumpColorMap("flames.txt", "standard");	// No TP around for this
        	dumpColorMap("sk89q.txt", "standard");	// No TP around for this
        	dumpColorMap("amidst.txt", "standard");	// No TP around for this
        }
        
        if (configuration.getBoolean("dumpBlockState", false)) {
        	Log.info("Block State Dump");
        	Log.info("----------------");
        	for (int i = 0; i < DynmapBlockState.getGlobalIndexMax(); i++) {
        		DynmapBlockState bs = DynmapBlockState.getStateByGlobalIndex(i);
        		if (bs != null) {
        			Log.info(String.format("%d: %s (index %d)", i, bs.toString(), bs.stateIndex));
        		}
        	}
        	Log.info("----------------");
        }
        if (configuration.getBoolean("dumpBlockNames", false)) {
        	Log.info("Block Name dump");
        	Log.info("---------------");
        	for (int i = 0; i < DynmapBlockState.getGlobalIndexMax(); ) {
    			DynmapBlockState bs = DynmapBlockState.getStateByGlobalIndex(i);
    			if (bs != null) {
    				Log.info(String.format("%d,%s,%d", i, bs.blockName, bs.getStateCount()));
    				i += bs.getStateCount();
    			}
    			else {
    				i++;
    			}
        	}
        	Log.info("---------------");
        }
        return true;
    }
    
    void dumpColorMap(String id, String name) {
        int[] sides = new int[] { BlockStep.Y_MINUS.ordinal(), BlockStep.X_PLUS.ordinal(), BlockStep.Z_PLUS.ordinal(), 
                BlockStep.Y_PLUS.ordinal(), BlockStep.X_MINUS.ordinal(), BlockStep.Z_MINUS.ordinal() };
        FileWriter fw = null;
        try {
            fw = new FileWriter(new File(new File(getDataFolder(), "colorschemes"), id));
            TexturePack tp = TexturePack.getTexturePack(this, name);
            if (tp == null) return;
            tp = tp.resampleTexturePack(1);
            if (tp == null) return;
            Color c = new Color();
            for (int gidx = 0; gidx < DynmapBlockState.getGlobalIndexMax(); gidx++) {
                DynmapBlockState blk = DynmapBlockState.getStateByGlobalIndex(gidx);
                if (blk.isAir()) continue;
                int meta0color = 0;
                HDBlockStateTextureMap map = HDBlockStateTextureMap.getByBlockState(blk);
                boolean done = false;
                for (int i = 0; (!done) && (i < sides.length); i++) {
                    int idx = map.getIndexForFace(sides[i]);
                    if (idx < 0) continue;
                    int rgb[] = tp.getTileARGB(idx % 1000000);
                    if (rgb == null) continue;
                    if (rgb[0] == 0) continue;
                    c.setARGB(rgb[0]);
                    idx = (idx / 1000000);
                    switch(idx) {
                        case 1: // grass
                        case 18: // grass
                        	Log.verboseinfo("Used grass for " + blk);
                            c.blendColor(tp.getTrivialGrassMultiplier() | 0xFF000000);
                            break;
                        case 2: // foliage
                        case 19: // foliage
                        case 22: // foliage
                        	Log.verboseinfo("Used foliage for " + blk);
                            c.blendColor(tp.getTrivialFoliageMultiplier() | 0xFF000000);
                            break;
                        case 13: // pine
                            c.blendColor(0x619961 | 0xFF000000);
                            break;
                        case 14: // birch
                            c.blendColor(0x80a755 | 0xFF000000);
                            break;
                        case 15: // lily
                            c.blendColor(0x208030 | 0xFF000000);
                            break;
                        case 3: // water
                        case 20: // water
                        	Log.verboseinfo("Used water for " + blk);
                            c.blendColor(tp.getTrivialWaterMultiplier() | 0xFF000000);
                            break;
                        case 12: // clear inside
                            if (blk.isWater()) { // special case for water
                            	Log.verboseinfo("Used water for " + blk);
                                c.blendColor(tp.getTrivialWaterMultiplier() | 0xFF000000);
                            }
                            break;
                    }
                    int custmult = tp.getCustomBlockMultiplier(blk);
                    if (custmult != 0xFFFFFF) {
                    	Log.info(String.format("Custom color: %06x for %s", custmult, blk));
                        if ((custmult & 0xFF000000) == 0) {
                            custmult |= 0xFF000000;
                        }
                        c.blendColor(custmult);
                    }
                    String ln = "";
                    if (blk.stateIndex == 0) {
                        meta0color = c.getARGB();
                        ln = blk.blockName + " ";
                    }
                    else {
                        ln = blk + " ";
                    }
                    if ((blk.stateIndex == 0) || (meta0color != c.getARGB())) {
                        ln += c.getRed() + " " + c.getGreen() + " " + c.getBlue() + " " + c.getAlpha();
                        ln += " " + (c.getRed()*4/5) + " " + (c.getGreen()*4/5) + " " + (c.getBlue()*4/5) + " " + c.getAlpha();
                        ln += " " + (c.getRed()/2) + " " + (c.getGreen()/2) + " " + (c.getBlue()/2) + " " + c.getAlpha();
                        ln += " " + (c.getRed()*2/5) + " " + (c.getGreen()*2/5) + " " + (c.getBlue()*2/5) + " " + c.getAlpha() + "\n";
                        fw.write(ln);
                    }
                    done = true;
                }
            }
        } catch (IOException iox) {
        } finally {
            if (fw != null) { try { fw.close(); } catch (IOException x) {} }
            Log.info("Dumped RP=" + name + " to " + id);
        }
    }

    private void playerJoined(DynmapPlayer p) {
        playerList.updateOnlinePlayers(null);
        if((fullrenderplayerlimit > 0) || (updateplayerlimit > 0)) {
            int pcnt = getServer().getOnlinePlayers().length;
            
            if ((fullrenderplayerlimit > 0) && (pcnt == fullrenderplayerlimit)) {
                if(getPauseFullRadiusRenders() == false) {  /* If not paused, pause it */
                    setPauseFullRadiusRenders(true);
                    Log.info("Pause full/radius renders - player limit reached");
                    didfullpause = true;
                }
                else {
                    didfullpause = false;
                }
            }
            if ((updateplayerlimit > 0) && (pcnt == updateplayerlimit)) {
                if(getPauseUpdateRenders() == false) {  /* If not paused, pause it */
                    setPauseUpdateRenders(true);
                    Log.info("Pause tile update renders - player limit reached");
                    didupdatepause = true;
                }
                else {
                    didupdatepause = false;
                }
            }
        }
        /* Check sort weight permissions list */
        if ((sortPermissionNodes != null) && (sortPermissionNodes.size() > 0)) {
            int ord;
            for (ord = 0; ord < sortPermissionNodes.size(); ord++) {
                if (p.hasPermissionNode(sortPermissionNodes.get(ord))) {
                    break;
                }
            }
            p.setSortWeight(ord);
        }
        else {
            p.setSortWeight(0); // Initialize to zero
        }
        /* And re-attach to active jobs */
        if(mapManager != null)
            mapManager.connectTasksToPlayer(p);
    }

    /* Called by plugin each time a player quits the server */
    private void playerQuit(DynmapPlayer p) {
        playerList.updateOnlinePlayers(p.getName());
        if ((fullrenderplayerlimit > 0) || (updateplayerlimit > 0)) {
            /* Quitting player is still online at this moment, so discount count by 1 */
            int pcnt = getServer().getOnlinePlayers().length - 1;
            if ((fullrenderplayerlimit > 0) && (pcnt == (fullrenderplayerlimit - 1))) {
                if(didfullpause && getPauseFullRadiusRenders()) {  /* Only unpause if we did the pause */
                    setPauseFullRadiusRenders(false);
                    Log.info("Resume full/radius renders - below player limit");
                }
                didfullpause = false;
            }
            if ((updateplayerlimit > 0) && (pcnt == (updateplayerlimit - 1))) {
                if(didupdatepause && getPauseUpdateRenders()) {  /* Only unpause if we did the pause */
                    setPauseUpdateRenders(false);
                    Log.info("Resume tile update renders - below player limit");
                }
                didupdatepause = false;
            }
        }
    }
    
    public void updateConfigHashcode() {
        config_hashcode = (int)System.currentTimeMillis();
    }
    
    public int getConfigHashcode() {
        return config_hashcode;
    }

    public boolean isCTMSupportEnabled() {
        return ctmsupport;
    }

    public boolean isCustomColorsSupportEnabled() {
        return customcolorssupport;
    }

    public Set<String> getIPBans() {
        return getServer().getIPBans();
    }

    public void disableCore() {
        if (mapManager != null) mapManager.beginShutdown();
        stopWebServer();

        if (componentManager != null) {
            int componentCount = componentManager.components.size();
            for(Component component : componentManager.components) {
                component.dispose();
            }
            componentManager.clear();
            Log.info("Unloaded " + componentCount + " components.");
        }
        
        if (mapManager != null) {
            mapManager.stopRendering();
            mapManager = null;
        }
        if (defaultStorage != null) {
        	defaultStorage.shutdownStorage();
        }
        playerfacemgr = null;
        /* Clean up registered listeners */
        listenerManager.cleanup();
        
        /* Don't clean up markerAPI - other plugins may still be accessing it */
        
        Debug.clearDebuggers();
    }

    private void startWebServer() {
        stopWebServer();
        try {
            webServer = new StaticFileWebServer(this, configuration, dataDirectory, webpath);
            webServer.start();
        } catch (IOException iox) {
            webServer = null;
            Log.severe("Failed to start internal webserver", iox);
        }
    }

    private void stopWebServer() {
        if (webServer != null) {
            webServer.stop();
            webServer = null;
        }
    }

    private static File combinePaths(File parent, String path) {
        return combinePaths(parent, new File(path));
    }

    private static File combinePaths(File parent, File path) {
        if (path.isAbsolute())
            return path;
        return new File(parent, path.getPath());
    }

    public File getFile(String path) {
        return combinePaths(getDataFolder(), path);
    }

    protected void loadDebuggers() {
        List<ConfigurationNode> debuggersConfiguration = configuration.getNodes("debuggers");
        Debug.clearDebuggers();
        for (ConfigurationNode debuggerConfiguration : debuggersConfiguration) {
            try {
                Class<?> debuggerClass = Class.forName(debuggerConfiguration.getString("class"));
                Constructor<?> constructor = debuggerClass.getConstructor(DynmapCore.class, ConfigurationNode.class);
                Debugger debugger = (Debugger) constructor.newInstance(this, debuggerConfiguration);
                Debug.addDebugger(debugger);
            } catch (Exception e) {
                Log.severe("Error loading debugger: " + e);
                e.printStackTrace();
                continue;
            }
        }
    }

    /* Parse argument strings : handle quoted strings */
    public static String[] parseArgs(String[] args, DynmapCommandSender snd) {
        return parseArgs(args, snd, false);
    }

    /* Parse argument strings : handle quoted strings */
    public static String[] parseArgs(String[] args, DynmapCommandSender snd, boolean allowUnclosedQuotes) {
        ArrayList<String> rslt = new ArrayList<String>();
        /* Build command line, so we can parse our way - make sure there is trailing space */
        String cmdline = "";
        for(int i = 0; i < args.length; i++) {
            cmdline += args[i] + " ";
        }
        boolean inquote = false;
        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < cmdline.length(); i++) {
            char c = cmdline.charAt(i);
            if(inquote) {   /* If in quote, accumulate until end or another quote */
                if(c == '\"') { /* End quote */
                    inquote = false;
                }
                else {
                    sb.append(c);
                }
            }
            else if(c == '\"') {    /* Start of quote? */
                inquote = true;
            }
            else if(c == ' ') { /* Ending space? */
                rslt.add(sb.toString());
                sb.setLength(0);
            }
            else {
                sb.append(c);
            }
        }
        if(inquote) {  // If still in quote
            if(allowUnclosedQuotes) {
                if(sb.length() > 1) { // Add remaining input without trailing space
                    rslt.add(sb.substring(0, sb.length() - 1));
                }
            } else { // Syntax error
                snd.sendMessage("Error: unclosed doublequote");
                return null;
            }
        }
        return rslt.toArray(new String[rslt.size()]);
    }

    private static final Set<String> commands = new HashSet<String>(Arrays.asList(new String[] {
        "performance",
        "render",
        "hide",
        "show",
        "version",
        "fullrender",
        "cancelrender",
        "radiusrender",
        "updaterender",
        "stats",
        "triggerstats",
        "resetstats",
        "sendtoweb",
        "pause",
        "purgequeue",
        "purgemap",
        "purgeworld",
        "quiet",
        "dumpmemory",
        "url",
        "help"}));

    private static class CommandInfo {
        final String cmd;
        final String subcmd;
        final String args;
        final String helptext;
        public CommandInfo(String cmd, String subcmd, String helptxt) {
            this.cmd = cmd;
            this.subcmd = subcmd;
            this.helptext = helptxt;
            this.args = "";
        }
        public CommandInfo(String cmd, String subcmd, String args, String helptxt) {
            this.cmd = cmd;
            this.subcmd = subcmd;
            this.args = args;
            this.helptext = helptxt;
        }
        public boolean matches(String c, String sc) {
            return (cmd.equals(c) && subcmd.equals(sc));
        }
        public boolean matches(String c) {
            return cmd.equals(c);
        }
    };
    
    private static final CommandInfo[] commandinfo = {
        new CommandInfo("dynmap", "performance", "status | tps <slow> <critical> | parallelrendercnt <count> | reset", "AirMap runtime performance administration."),
        new CommandInfo("dynmap", "", "Control execution of AirMap."),
        new CommandInfo("dynmap", "hide", "Hides the current player from the map."),
        new CommandInfo("dynmap", "hide", "<player>", "Hides <player> on the map."),
        new CommandInfo("dynmap", "show", "Shows the current player on the map."),
        new CommandInfo("dynmap", "show", "<player>", "Shows <player> on the map."),
        new CommandInfo("dynmap", "render", "Renders the tile at your location."),
        new CommandInfo("dynmap", "fullrender", "Render all maps for entire world from your location."),
        new CommandInfo("dynmap", "fullrender", "<world>", "Render all maps for world <world>."),
        new CommandInfo("dynmap", "fullrender", "<world>:<map>", "Render map <map> of world <world>."),
        new CommandInfo("dynmap", "fullrender", "resume <world>", "Resume render of all maps for world <world>. Skip already rendered tiles."),
        new CommandInfo("dynmap", "fullrender", "resume <world>:<map>", "Resume render of map <map> of world <world>. Skip already rendered tiles."),
        new CommandInfo("dynmap", "radiusrender", "<radius>", "Render at least <radius> block radius from your location on all maps."),
        new CommandInfo("dynmap", "radiusrender", "<radius> <mapname>", "Render at least <radius> block radius from your location on map <mapname>."),
        new CommandInfo("dynmap", "radiusrender", "<world> <x> <z> <radius>", "Render at least <radius> block radius from location <x>,<z> on world <world>."),
        new CommandInfo("dynmap", "radiusrender", "<world> <x> <z> <radius> <map>", "Render at least <radius> block radius from location <x>,<z> on world <world> on map <map>."),
        new CommandInfo("dynmap", "updaterender", "Render updates starting at your location on all maps."),
        new CommandInfo("dynmap", "updaterender", "<map>", "Render updates starting at your location on map <map>."),
        new CommandInfo("dynmap", "updaterender", "<world> <x> <z> <map>", "Render updates starting at location <x>,<z> on world <world> for map <map>."),
        new CommandInfo("dynmap", "cancelrender", "Cancels any active renders on current world."),
        new CommandInfo("dynmap", "cancelrender", "<world>", "Cancels any active renders of world <world>."),
        new CommandInfo("dynmap", "stats", "Show render statistics."),
        new CommandInfo("dynmap", "triggerstats", "Show render update trigger statistics."),
        new CommandInfo("dynmap", "resetstats", "Reset render statistics."),
        new CommandInfo("dynmap", "sendtoweb", "<msg>", "Send message <msg> to web users."),
        new CommandInfo("dynmap", "purgequeue", "Empty all pending tile updates from update queue."),
        new CommandInfo("dynmap", "purgequeue", "<world>", "Empty all pending tile updates from update queue for world <world>."),
        new CommandInfo("dynmap", "purgemap", "<world> <map>", "Delete all existing tiles for map <map> on world <world>."),
        new CommandInfo("dynmap", "purgeworld", "<world>", "Delete all existing directories for world <world>."),
        new CommandInfo("dynmap", "pause", "Show render pause state."),
        new CommandInfo("dynmap", "pause", "<all|none|full|update>", "Set render pause state."),
        new CommandInfo("dynmap", "quiet", "Stop output from active jobs."),
        new CommandInfo("dynmap", "version", "Return version information"),
        new CommandInfo("dynmap", "dumpmemory", "Return mempry use information"),
        new CommandInfo("dynmap", "url", "Return configured URL for AirMap web"),
        new CommandInfo("dmarker", "", "Manipulate map markers."),
        new CommandInfo("dmarker", "add", "<label>", "Add new marker with label <label> at current location (use double-quotes if spaces needed)."),
        new CommandInfo("dmarker", "add", "id:<id> <label>", "Add new marker with ID <id> at current location (use double-quotes if spaces needed)."),
        new CommandInfo("dmarker", "movehere", "<label>", "Move marker with label <label> to current location."),
        new CommandInfo("dmarker", "movehere", "id:<id>", "Move marker with ID <id> to current location."),
        new CommandInfo("dmarker", "update", "<label> icon:<icon> newlabel:<newlabel>", "Update marker with ID <id> with new label <newlabel> and new icon <icon>."),
        new CommandInfo("dmarker", "delete", "<label>", "Delete marker with label of <label>."),
        new CommandInfo("dmarker", "delete", "id:<id>", "Delete marker with ID of <id>."),
        new CommandInfo("dmarker", "list", "List details of all markers."),
        new CommandInfo("dmarker", "icons", "List details of all icons."),
        new CommandInfo("dmarker", "addset", "<label>", "Add marker set with label <label>."),
        new CommandInfo("dmarker", "addset", "id:<id> <label>", "Add marker set with ID <id> and label <label>."),
        new CommandInfo("dmarker", "updateset", "id:<id> newlabel:<newlabel>", "Update marker set with ID <id> with new label <newlabel>."),
        new CommandInfo("dmarker", "updateset", "<label> newlabel:<newlabel>", "Update marker set with label <label> to new label <newlabel>."),
        new CommandInfo("dmarker", "deleteset", "<label>", "Delete marker set with label <label>."),
        new CommandInfo("dmarker", "deleteset", "id:<id>", "Delete marker set with ID of <id>."),
        new CommandInfo("dmarker", "listsets", "List all marker sets."),
        new CommandInfo("dmarker", "addicon", "id:<id> <label> file:<filename>", "Install new icon with ID <id> using image file <filename>"),
        new CommandInfo("dmarker", "updateicon", "id:<id> newlabel:<newlabel> file:<filename>", "Update existing icon with ID of <id> with new label or file."),
        new CommandInfo("dmarker", "updateicon", "<label> newlabel:<newlabel> file:<filename>", "Update existing icon with label of <label> with new label or file."),
        new CommandInfo("dmarker", "deleteicon", "id:<id>", "Remove icon with ID of <id>."),
        new CommandInfo("dmarker", "deleteicon", "<label>", "Remove icon with label of <label>."),
        new CommandInfo("dmarker", "addcorner", "Add corner to corner list using current location."),
        new CommandInfo("dmarker", "addcorner", "<x> <y> <z> <world>", "Add corner with coordinate <x>, <y>, <z> on world <world> to corner list."),
        new CommandInfo("dmarker", "clearcorners", "Clear corner list."),
        new CommandInfo("dmarker", "addarea", "<label>", "Add new area marker with label of <label> using current corner list."),
        new CommandInfo("dmarker", "addarea", "id:<id> <label>", "Add new area marker with ID of <id> using current corner list."),
        new CommandInfo("dmarker", "deletearea", "<label>", "Delete area marker with label of <label>."),
        new CommandInfo("dmarker", "deletearea", "id:<id> <label>", "Delete area marker with ID of <id>."),
        new CommandInfo("dmarker", "listareas", "List details of all area markers."),
        new CommandInfo("dmarker", "updatearea", "<label> <arg>:<value> ...", "Update attributes of area marker with label of <label>."),
        new CommandInfo("dmarker", "updatearea", "id:<id> <arg>:<value> ...", "Update attributes of area marker with ID of <id>."),
        new CommandInfo("dmarker", "addline", "<label>", "Add new poly-line marker with label of <label> using current corner list."),
        new CommandInfo("dmarker", "addline", "id:<id> <label>", "Add new poly-line marker with ID of <id> using current corner list."),
        new CommandInfo("dmarker", "deleteline", "<label>", "Delete poly-line marker with label of <label>."),
        new CommandInfo("dmarker", "deleteline", "id:<id>", "Delete poly-line marker with ID of <id>."),
        new CommandInfo("dmarker", "listlines", "List details of all poly-line markers."),
        new CommandInfo("dmarker", "updateline", "<label> <arg>:<value> ...", "Update attributes of poly-line marker with label of <label>."),
        new CommandInfo("dmarker", "updateline", "id:<id> <arg>:<value> ...", "Update attributes of poly-line marker with ID of <id>."),
        new CommandInfo("dmarker", "addcircle", "<label> radius:<rad>", "Add new circle centered at current location with radius of <radius> and label of <label>."),
        new CommandInfo("dmarker", "addcircle", "id:<id> <label> radius:<rad>", "Add new circle centered at current location with radius of <radius> and ID of <id>."),
        new CommandInfo("dmarker", "addcircle", "<label> radius:<rad> x:<x> y:<y> z:<z> world:<world>", "Add new circle centered at <x>,<y>,<z> on world <world> with radius of <rad> and label of <label>."),
        new CommandInfo("dmarker", "deletecircle", "<label>", "Delete circle with label of <label>."),
        new CommandInfo("dmarker", "deletecircle", "id:<id>", "Delete circle with ID of <id>."),
        new CommandInfo("dmarker", "listcircles", "List details of all circles."),
        new CommandInfo("dmarker", "updatecircle", "<label> <arg>:<value> ...", "Update attributes of circle with label of <label>."),
        new CommandInfo("dmarker", "updatecircle", "id:<id> <arg>:<value> ...", "Update attributes of circle with ID of <id>."),
        new CommandInfo("dmap", "", "List and modify AirMap configuration."),
        new CommandInfo("dmap", "worldlist", "List all worlds configured (enabled or disabled)."),
        new CommandInfo("dmap", "worldset", "<world> enabled:<true|false>", "Enable or disable world named <world>."),
        new CommandInfo("dmap", "worldset", "<world> center:<x/y/z|here|default>", "Set map center for world <world> to ccoordinates <x>,<y>,<z>."),
        new CommandInfo("dmap", "worldset", "<world> extrazoomout:<N>", "Set extra zoom out levels for world <world>."),
        new CommandInfo("dmap", "maplist", "<world>", "List all maps for world <world>"),
        new CommandInfo("dmap", "mapdelete", "<world>:<map>", "Delete map <map> from world <world>."),
        new CommandInfo("dmap", "mapadd", "<world>:<map> <attrib>:<value> <attrib>:<value>", "Create map for world <world> with name <map> using provided attributes."),
        new CommandInfo("dmap", "mapset", "<world>:<map> <attrib>:<value> <attrib>:<value>", "Update map <map> of world <world> with new attribute values."),
        new CommandInfo("dmap", "worldreset", "<world>", "Reset world <world> to default template for world type"),
        new CommandInfo("dmap", "worldreset", "<world> <templatename>", "Reset world <world> to template <templatename>."),
        new CommandInfo("dmap", "worldgetlimits", "<world>", "List visibity and hidden limits for world"),
        new CommandInfo("dmap", "worldaddlimit", "<world> corner1:<x>/<z> corner2:<x>/<z>", "Add rectangular visibilty limit"),
        new CommandInfo("dmap", "worldaddlimit", "<world> type:round center:<x>/<z> radius:<radius>", "Add round visibilty limit"),
        new CommandInfo("dmap", "worldaddlimit", "<world> limittype:hidden corner1:<x>/<z> corner2:<x>/<z>", "Add rectangular hidden limit"),
        new CommandInfo("dmap", "worldaddlimit", "<world> limittype:hidden hitype:round center:<x>/<z> radius:<radius>", "Add round hidden limit"),
        new CommandInfo("dmap", "worldremovelimit", "<world> <limit-index>", "Remove world limit with index limit-index"),        
        new CommandInfo("dynmapexp", "", "Set and execute exports in OBJ format."),
        new CommandInfo("dynmapexp", "set", "<attrib> <value> ...", "Set bounds attributes for OBJ export."),
        new CommandInfo("dynmapexp", "reset", "Reset all bounds for OBJ export."),
        new CommandInfo("dynmapexp", "pos0", "Set first corner of bounds to player's position."),
        new CommandInfo("dynmapexp", "pos1", "Set second corner of bounds to player's position."),
        new CommandInfo("dynmapexp", "radius", "<radius>", "Set bounds to radius <radius> around player's position."),
        new CommandInfo("dynmapexp", "export", "<name>", "Export map data to <name>.zip in export path."),
        new CommandInfo("dynmapexp", "purge", "<name>", "Purge exported map data <name>.zip from export path.")
    };
    
    public void printCommandHelp(DynmapCommandSender sender, String cmd, String subcmd) {
        boolean matched = false;
        if((subcmd != null) && (!subcmd.equals(""))) {
            for(CommandInfo ci : commandinfo) {
                if(ci.matches(cmd, subcmd)) {
                    sender.sendMessage(String.format("/%s %s %s - %s", ci.cmd, ci.subcmd, ci.args, ci.helptext));
                    matched = true;
                }
            }
            if(!matched) {
                sender.sendMessage("Invalid subcommand: " + subcmd);
            }
            else {
                return;
            }
        }
        for(CommandInfo ci : commandinfo) {
            if(ci.matches(cmd, "")) {
                sender.sendMessage(String.format("/%s - %s", ci.cmd, ci.helptext));
            }
        }
        String subcmdlist = " Valid subcommands:";
        TreeSet<String> ts = new TreeSet<String>();
        for(CommandInfo ci : commandinfo) {
            if(ci.matches(cmd)) {
                ts.add(ci.subcmd);
            }
        }
        for(String sc : ts) {
            subcmdlist += " " + sc;
        }
        sender.sendMessage(subcmdlist);
    }

    /**
     * Returns tab completion suggestions for subcommands
     *
     * @param sender - The command sender requesting the tab completion suggestions
     * @param cmd    - The top level command to suggest for
     * @param arg    - Optional partial subcommand name to filter by
     * @return List of tab completion suggestions
     */
    List<String> getSubcommandSuggestions(DynmapCommandSender sender, String cmd, String arg) {
        List<String> suggestions = new ArrayList<>();

        for (CommandInfo ci : commandinfo) {
            //TODO: Permission checks
            if (ci.matches(cmd) && ci.subcmd.startsWith(arg) && !suggestions.contains(ci.subcmd)) {
                suggestions.add(ci.subcmd);
            }
        }

        return suggestions;
    }

    /**
     * Returns tab completion suggestions for world names
     *
     * @param arg - Partial world name to filter by
     * @return List of tab completion suggestions
     */
    public List<String> getWorldSuggestions(String arg) {
        return mapManager.getWorlds().stream()
                .map(DynmapWorld::getName)
                .filter(name -> name.startsWith(arg))
                .collect(Collectors.toList());
    }

    /**
     * Returns tab completion suggestions for map names of a specific world
     *
     * @param worldName      - Name of the world
     * @param mapArg         - Partial map name to filter by
     * @param colonSeparated - Whether to return suggestions in world:map format
     * @return List of tab completion suggestions
     */
    List<String> getMapSuggestions(String worldName, String mapArg, boolean colonSeparated) {
        DynmapWorld world = mapManager.getWorld(worldName);

        if (world != null) {
            //Don't suggest anything if the argument contains a space as the client doesn't handle this well
            if(mapArg.contains(" ")) {
                return Collections.emptyList();
            }

            return world.maps.stream()
                    .filter(map -> map.getName().startsWith(mapArg))
                    .map(map -> {
                        if (map.getName().contains(" ")) { //Quote if map name contains a space
                            return "\"" + (colonSeparated ? worldName + ":" + map.getName() : map.getName()) + "\"";
                        } else {
                            return colonSeparated ? worldName + ":" + map.getName() : map.getName();
                        }
                    })
                    .collect(Collectors.toList());
        }

        return Collections.emptyList();
    }

    /**
     * Returns tab completion suggestions for map names without a world name, in world:map format
     *
     * @param arg - Partial world:map name to filter by
     * @return List of tab completion suggestions
     */
    List<String> getMapSuggestions(String arg) {
        int colon = arg.indexOf(":");
        final String worldName = (colon >= 0) ? arg.substring(0, colon) : arg;
        String mapArg = (colon >= 0) ? arg.substring(colon + 1) : null;

        //Don't suggest anything if the argument contains a space as the client doesn't handle this well
        if(arg.contains(" ")) {
            return Collections.emptyList();
        }

        if (mapArg != null) {
            return getMapSuggestions(worldName, mapArg, true);
        }

        List<String> suggestions = new ArrayList<>();

        mapManager.getWorlds().stream()
                .filter(world -> world.getName().startsWith(worldName))
                .forEach(world -> {
                    List<String> maps = world.maps.stream()
                            .map(map -> {
                                if (map.getName().contains(" ")) { //Quote if map name contains a space
                                    return "\"" + world.getName() + ":" + map.getName() + "\"";
                                } else {
                                    return world.getName() + ":" + map.getName();
                                }
                            })
                            .collect(Collectors.toList());
                    suggestions.addAll(maps);
                });

        return suggestions;
    }

    /**
     * Returns tab completion suggestions for field:value args based on the provided arguments
     * If the last provided argument contains a ":", values for the field will be suggested if present
     * Otherwise fields will be suggested if they do not already exist with a value in the provided arguments
     *
     * @param args - Array of already provided command arguments
     * @param fields - Map of possible field names and suppliers for values
     * @return List of tab completion suggestions
     */
    public List<String> getFieldValueSuggestions(String[] args, Map<String, Supplier<String[]>> fields) {
        if (args.length == 0 || fields == null || fields.isEmpty()) {
            return Collections.emptyList();
        }

        List<String> suggestions = new ArrayList<>(fields.keySet());
        String[] lastArgument = args[args.length - 1].split(":", 2);

        //If last argument is an incomplete field value, suggest matching values for that field.
        if (lastArgument.length == 2) {
            if (fields.containsKey(lastArgument[0])) {
                //Don't suggest anything if the value contains a space as the client doesn't handle this well
                if(lastArgument[1].contains(" ")) {
                    return Collections.emptyList();
                }

                return Arrays.stream(fields.get(lastArgument[0]).get())
                        .filter(value -> value.startsWith(lastArgument[1]))
                        //Format suggestions as field:value, quoting the value if it contains a space
                        .map(value -> lastArgument[0] + ":" + (value.contains(" ") ? "\"" + value + "\"" : value))
                        .collect(Collectors.toList());
            } else {
                return Collections.emptyList();
            }
        }

        //Remove fields with values in previous args from suggestions
        for (String arg : args) {
            String[] value = arg.split(":");

            if (suggestions.contains(value[0]) && value.length == 2) {
                suggestions.remove(value[0]);
            }
        }

        //Suggest remaining fields
        return suggestions.stream().
                filter(field -> field.startsWith(args[args.length - 1]))
                .map(field -> field + ":")
                .collect(Collectors.toList());
    }

    public boolean processCommand(DynmapCommandSender sender, String cmd, String commandLabel, String[] args) {
        if (mapManager == null) { // Initialization faulure
            sender.sendMessage("AirMap failed to initialize properly: commands not available");
            return true;
        }
        if(cmd.equalsIgnoreCase("dmarker")) {
            if(!MarkerAPIImpl.onCommand(this, sender, cmd, commandLabel, args)) {
                printCommandHelp(sender, cmd, (args.length > 0)?args[0]:"");
            }
            return true;
        }
        if (cmd.equalsIgnoreCase("dmap")) {
            if(!dmapcmds.processCommand(sender, cmd, commandLabel, args, this)) {
                printCommandHelp(sender, cmd, (args.length > 0)?args[0]:"");
            }
            return true;
        }
        if (cmd.equalsIgnoreCase("dynmapexp")) {
            if(!dynmapexpcmds.processCommand(sender, cmd, commandLabel, args, this)) {
                printCommandHelp(sender, cmd, (args.length > 0)?args[0]:"");
            }
            return true;
        }
        if (!cmd.equalsIgnoreCase("dynmap"))
            return false;
        DynmapPlayer player = null;
        if (sender instanceof DynmapPlayer)
            player = (DynmapPlayer) sender;
        /* Re-parse args - handle doublequotes */
        args = parseArgs(args, sender);
        
        if(args == null) {
            printCommandHelp(sender, cmd, "");
            return true;
        }

        if (args.length > 0) {
            String c = args[0];
            if (!commands.contains(c)) {
                printCommandHelp(sender, cmd, "");
                return true;
            }
            
            if (c.equals("performance")) {
                if (checkPlayerPermission(sender, "performance")) mapManager.performanceCommand(sender, args);
                return true;
            } else if (c.equals("render") && checkPlayerPermission(sender,"render")) {
                if (player != null) {
                    DynmapLocation loc = player.getLocation();
                    if (loc != null) {
                        mapManager.touch(loc.world, (int)loc.x, (int)loc.y, (int)loc.z, "render");
                        sender.sendMessage("Tile render queued.");
                    }
                }
                else {
                    sender.sendMessage("Command can only be issued by player.");
                }
            }
            else if(c.equals("radiusrender") && checkPlayerPermission(sender,"radiusrender")) {
                int radius = 0;
                String mapname = null;
                DynmapLocation loc = null;
                if((args.length == 2) || (args.length == 3)) {  /* Just radius, or <radius> <map> */
                    try {
                        radius = Integer.parseInt(args[1]); /* Parse radius */
                    } catch (NumberFormatException nfe) {
                        sender.sendMessage("Invalid radius: " + args[1]);
                        return true;
                    }
                    if(radius < 0)
                        radius = 0;
                    if(args.length > 2)
                        mapname = args[2];
                    if (player != null)
                        loc = player.getLocation();
                    else
                        sender.sendMessage("Command require <world> <x> <z> <radius> if issued from console.");
                }
                else if(args.length > 3) {  /* <world> <x> <z> */
                    DynmapWorld w = mapManager.worldsLookup.get(args[1]);   /* Look up world */
                    if(w == null) {
                        sender.sendMessage("World '" + args[1] + "' not defined/loaded");
                    }
                    int x = 0, z = 0;
                    try {
                        x = Integer.parseInt(args[2]);
                    } catch (NumberFormatException nfe) {
                        sender.sendMessage("Invalid x coord: " + args[2]);
                        return true;
                    }
                    try {
                        z = Integer.parseInt(args[3]);
                    } catch (NumberFormatException nfe) {
                        sender.sendMessage("Invalid z coord: " + args[3]);
                        return true;
                    }
                    if(args.length > 4) {
                        try {
                            radius = Integer.parseInt(args[4]);
                        } catch (NumberFormatException nfe) {
                            sender.sendMessage("Invalid radius: " + args[4]);
                            return true;
                        }
                    }
                    if(args.length > 5)
                        mapname = args[5];
                    if(w != null)
                        loc = new DynmapLocation(w.getName(), x, 64, z);
                }
                if(loc != null)
                    mapManager.renderWorldRadius(loc, sender, mapname, radius);
            } else if(c.equals("updaterender") && checkPlayerPermission(sender,"updaterender")) {
                String mapname = null;
                DynmapLocation loc = null;
                if(args.length <= 3) {  /* Just command, or command plus map */
                    if(args.length > 1)
                        mapname = args[1];
                    if (player != null)
                        loc = player.getLocation();
                    else
                        sender.sendMessage("Command require <world> <x> <z> <mapname> if issued from console.");
                }
                else {  /* <world> <x> <z> */
                    DynmapWorld w = mapManager.worldsLookup.get(args[1]);   /* Look up world */
                    if(w == null) {
                        sender.sendMessage("World '" + args[1] + "' not defined/loaded");
                    }
                    int x = 0, z = 0;
                    try {
                        x = Integer.parseInt(args[2]);
                    } catch (NumberFormatException nfe) {
                        sender.sendMessage("Invalid x coord: " + args[2]);
                        return true;
                    }
                    try {
                        z = Integer.parseInt(args[3]);
                    } catch (NumberFormatException nfe) {
                        sender.sendMessage("Invalid z coord: " + args[3]);
                        return true;
                    }
                    if(args.length > 4)
                        mapname = args[4];
                    if(w != null)
                        loc = new DynmapLocation(w.getName(), x, 64, z);
                }
                if(loc != null)
                    mapManager.renderFullWorld(loc, sender, mapname, true, false);
            } else if (c.equals("hide")) {
                if (args.length == 1) {
                    if(player != null && checkPlayerPermission(sender,"hide.self")) {
                        playerList.setVisible(player.getName(),false);
                        sender.sendMessage("You are now hidden on AirMap.");
                    }
                } else if (checkPlayerPermission(sender,"hide.others")) {
                    for (int i = 1; i < args.length; i++) {
                        playerList.setVisible(args[i],false);
                        sender.sendMessage(args[i] + " is now hidden on AirMap.");
                    }
                }
            } else if (c.equals("show")) {
                if (args.length == 1) {
                    if(player != null && checkPlayerPermission(sender,"show.self")) {
                        playerList.setVisible(player.getName(),true);
                        sender.sendMessage("You are now visible on AirMap.");
                    }
                } else if (checkPlayerPermission(sender,"show.others")) {
                    for (int i = 1; i < args.length; i++) {
                        playerList.setVisible(args[i],true);
                        sender.sendMessage(args[i] + " is now visible on AirMap.");
                    }
                }
            } else if (c.equals("fullrender") && checkPlayerPermission(sender,"fullrender")) {
                String map = null;
                if (args.length > 1) {
                    boolean resume = false;
                    for (int i = 1; i < args.length; i++) {
                        if (args[i].equalsIgnoreCase("resume")) {
                             resume = true;
                             continue;
                        }
                        int dot = args[i].indexOf(":");
                        DynmapWorld w;
                        String wname = args[i];
                        if(dot >= 0) {
                            wname = args[i].substring(0, dot);
                            map = args[i].substring(dot+1);
                        }
                        w = mapManager.getWorld(wname);
                        if(w != null) {
                            DynmapLocation loc;
                            if(w.center != null)
                                loc = w.center;
                            else
                                loc = w.getSpawnLocation();
                            mapManager.renderFullWorld(loc,sender, map, false, resume);
                        }
                        else
                            sender.sendMessage("World '" + wname + "' not defined/loaded");
                    }
                } else if (player != null) {
                    DynmapLocation loc = player.getLocation();
                    if(args.length > 1)
                        map = args[1];
                    if(loc != null)
                        mapManager.renderFullWorld(loc, sender, map, false, false);
                } else {
                    sender.sendMessage("World name is required");
                }
            } else if (c.equals("cancelrender") && checkPlayerPermission(sender,"cancelrender")) {
                if (args.length > 1) {
                    for (int i = 1; i < args.length; i++) {
                        DynmapWorld w = mapManager.getWorld(args[i]);
                        if(w != null)
                            mapManager.cancelRender(w.getName(), sender);
                        else
                            sender.sendMessage("World '" + args[i] + "' not defined/loaded");
                    }
                } else if (player != null) {
                    DynmapLocation loc = player.getLocation();
                    if(loc != null)
                        mapManager.cancelRender(loc.world, sender);
                } else {
                    sender.sendMessage("World name is required");
                }
            } else if (c.equals("purgequeue") && checkPlayerPermission(sender, "purgequeue")) {
                if (args.length > 1) {
                    for (int i = 1; i < args.length; i++) {
                        mapManager.purgeQueue(sender, args[i]);
                    }
                }
                else {
                    mapManager.purgeQueue(sender, null);
                }
            } else if (c.equals("purgemap") && checkPlayerPermission(sender,"purgemap")) {
                if (args.length > 2) {
                    mapManager.purgeMap(sender, args[1], args[2]);
                } else {
                    sender.sendMessage("World name and map name values are required");
                }
            } else if (c.equals("purgeworld") && checkPlayerPermission(sender,"purgeworld")) {
                if (args.length > 1) {
                    mapManager.purgeWorld(sender, args[1]);
                } else {
                    sender.sendMessage("World name is required");
                }
            } else if (c.equals("stats") && checkPlayerPermission(sender, "stats")) {
                if(args.length == 1)
                    mapManager.printStats(sender, null);
                else
                    mapManager.printStats(sender, args[1]);
            } else if (c.equals("triggerstats") && checkPlayerPermission(sender, "stats")) {
                mapManager.printTriggerStats(sender);
            } else if (c.equals("pause") && checkPlayerPermission(sender, "pause")) {
                if(args.length == 1) {
                }
                else if(args[1].equals("full")) {
                    setPauseFullRadiusRenders(true);
                    setPauseUpdateRenders(false);
                }
                else if(args[1].equals("update")) {
                    setPauseFullRadiusRenders(false);
                    setPauseUpdateRenders(true);
                }
                else if(args[1].equals("all")) {
                    setPauseFullRadiusRenders(true);
                    setPauseUpdateRenders(true);
                }
                else {
                    setPauseFullRadiusRenders(false);
                    setPauseUpdateRenders(false);
                }
                if(getPauseFullRadiusRenders())
                    sender.sendMessage("Full/Radius renders are PAUSED");
                else if (mapManager.getTPSFullRenderPause())
                    sender.sendMessage("Full/Radius renders are TPS PAUSED");
                else
                    sender.sendMessage("Full/Radius renders are ACTIVE");
                if(getPauseUpdateRenders())
                    sender.sendMessage("Update renders are PAUSED");
                else if (mapManager.getTPSUpdateRenderPause())
                    sender.sendMessage("Update renders are TPS PAUSED");
                else
                    sender.sendMessage("Update renders are ACTIVE");
                if (mapManager.getTPSZoomOutPause())
                    sender.sendMessage("Zoom out processing is TPS PAUSED");
                else
                    sender.sendMessage("Zoom out processing is ACTIVE");
            } else if (c.equals("resetstats") && checkPlayerPermission(sender, "resetstats")) {
                if(args.length == 1)
                    mapManager.resetStats(sender, null);
                else
                    mapManager.resetStats(sender, args[1]);
            } else if (c.equals("sendtoweb") && checkPlayerPermission(sender, "sendtoweb")) {
                String msg = "";
                for(int i = 1; i < args.length; i++) {
                    msg += args[i] + " ";
                }
                this.sendBroadcastToWeb("dynmap", msg);
            }
            else if (c.equals("quiet") && checkPlayerPermission(sender, "quiet")) {
                mapManager.setJobsQuiet(sender);
            }
            else if(c.equals("help")) {
                printCommandHelp(sender, cmd, (args.length > 1)?args[1]:"");
            }
            else if(c.equals("dumpmemory") && checkPlayerPermission(sender, "dumpmemory")) {
            	TexturePack.tallyMemory(sender);
            }
            else if(c.equals("version")) {
                sender.sendMessage("AirMap " + airMapVersion);
                sender.sendMessage("Build " + airMapBuild);
                sender.sendMessage("Revision " + airMapRevision);
                sender.sendMessage("Dynmap compatibility API " + dynmapCompatibilityVersion);
                sender.sendMessage("Implementation versions: core=" + this.getDynmapCoreVersion() + ", plugin=" + this.getDynmapPluginVersion());
            }
            else if (c.equals("url")) {
	                if (publicURL.length() > 0) {
	                    sender.sendMessage("AirMap URL for this server is: " + publicURL);
	                }
	                else {
	                    sender.sendMessage("URL of AirMap not configured");
	                }
            }
            return true;
        }
        printCommandHelp(sender, cmd, (args.length > 0)?args[0]:"");

        return true;
    }

    /**
     * Returns a list of tab completion suggestions for the given sender, command and command arguments.
     *
     * @param sender - The sender of the tab completion, used for permission checks
     * @param cmd - The top level command being tab completed
     * @param args - Array of extra command arguments
     * @return List of tab completion suggestions
     */
    public List<String> getTabCompletions(DynmapCommandSender sender, String cmd, String[] args) {
        if (mapManager == null) {
            return Collections.emptyList();
        }

        if (args.length == 0) {
            return getSubcommandSuggestions(sender, cmd, "");
        }

        if (args.length == 1) {
            return getSubcommandSuggestions(sender, cmd, args[0]);
        }

        if (cmd.equalsIgnoreCase("dmap")) {
            return dmapcmds.getTabCompletions(sender, args, this);
        }

        if (cmd.equalsIgnoreCase("dmarker")) {
            return markerapi.getTabCompletions(sender, args, this);
        }

        if (cmd.equalsIgnoreCase("dynmapexp")) {
            return dynmapexpcmds.getTabCompletions(sender, args, this);
        }

        if (!cmd.equalsIgnoreCase("dynmap")) {
            return Collections.emptyList();
        }

        /* Re-parse args - handle double quotes */
        args = parseArgs(args, sender, true);

        if (args == null || args.length <= 1) {
            return Collections.emptyList();
        }

        String subcommand = args[0];
        DynmapPlayer player = null;
        if (sender instanceof DynmapPlayer) {
            player = (DynmapPlayer) sender;
        }

        if (subcommand.equals("performance") && checkPlayerPermission(sender, "performance")) {
            if (args.length == 2) {
                String prefix = args[1];
                return Arrays.asList("status", "tps", "parallelrendercnt", "reset").stream()
                        .filter(value -> value.startsWith(prefix)).collect(Collectors.toList());
            }
        } else if (subcommand.equals("radiusrender") && checkPlayerPermission(sender, "radiusrender")) {
            if(args.length == 2) { // /dynmap radiusrender *<world>* <x> <z> <radius> <map>
                return getWorldSuggestions(args[1]);
            } if(args.length == 3 && player != null) { // /dynmap radiusrender <radius> *<mapname>*
            	try (Scanner sc = new Scanner(args[1])) {
            		if(sc.hasNextInt(10)) { //Only show map suggestions if a number was entered before
            			return getMapSuggestions(player.getLocation().world, args[2], false);
            		}
            	}
            } else if(args.length == 6) { // /dynmap radiusrender <world> <x> <z> <radius> *<map>*
                return getMapSuggestions(args[1], args[5], false);
            }
        } else if (subcommand.equals("updaterender") && checkPlayerPermission(sender, "updaterender")) {
            if(args.length == 2) { // /dynmap updaterender *<world>* <x> <z> <map>/*<map>*
                List<String> suggestions = getWorldSuggestions(args[1]);

                if(player != null) {
                    suggestions.addAll(getMapSuggestions(player.getLocation().world, args[1], false));
                }

                return suggestions;
            } else if(args.length == 5) { // /dynmap updaterender <world> <x> <z> *<map>*
                return getMapSuggestions(args[1], args[4], false);
            }
        } else if (subcommand.equals("hide") && checkPlayerPermission(sender, "hide.others")) {
            if(args.length == 2) { // /dynmap hide *<player>*
                final String arg = args[1];
                return playerList.getVisiblePlayers().stream()
                        .map(DynmapPlayer::getName)
                        .filter(name -> name.startsWith(arg))
                        .collect(Collectors.toList());
            }
        } else if (subcommand.equals("show") && checkPlayerPermission(sender, "show.others")) {
            if(args.length == 2) { // /dynmap show *<player>*
                final String arg = args[1];
                return playerList.getHiddenPlayers().stream()
                        .map(DynmapPlayer::getName)
                        .filter(name -> name.startsWith(arg))
                        .collect(Collectors.toList());
            }
        } else if (subcommand.equals("fullrender") && checkPlayerPermission(sender, "fullrender")) {
            List<String> suggestions = getWorldSuggestions(args[args.length - 1]); //World suggestions
            suggestions.addAll(getMapSuggestions(args[args.length - 1])); //world:map suggestions

            //Remove suggestions present in other arguments
            for (String arg : args) {
                suggestions.remove(arg.contains(" ") ? "\"" + arg + "\"" : arg);
            }

            //Add resume if previous argument wasn't resume
            if ("resume".startsWith(args[args.length - 1])
                    && (args.length == 2 || !args[args.length - 2].equals("resume"))) {
                suggestions.add("resume");
            }

            return suggestions;
        } else if ((subcommand.equals("cancelrender") && checkPlayerPermission(sender, "cancelrender"))
                || (subcommand.equals("purgequeue") && checkPlayerPermission(sender, "purgequeue"))) {
            List<String> suggestions = getWorldSuggestions(args[args.length - 1]);
            suggestions.removeAll(Arrays.asList(args)); //Remove worlds present in other arguments

            return suggestions;
        } else if (subcommand.equals("purgemap") && checkPlayerPermission(sender, "purgemap")) {
            if (args.length == 2) { // /dynmap purgemap *<world>* <map>
                return getWorldSuggestions(args[1]);
            } else if (args.length == 3) { // /dynmap purgemap <world> *<map>*
                return getMapSuggestions(args[1], args[2], false);
            }
        } else if ((subcommand.equals("purgeworld") && checkPlayerPermission(sender, "purgeworld"))
                || (subcommand.equals("stats") && checkPlayerPermission(sender, "stats"))
                || (subcommand.equals("resetstats") && checkPlayerPermission(sender, "resetstats"))) {
            if (args.length == 2) {
                return getWorldSuggestions(args[1]);
            }
        } else if (subcommand.equals("pause") && checkPlayerPermission(sender, "pause")) {
            List<String> suggestions = Arrays.asList("full", "update", "all", "none");

            if (args.length == 2) {
                final String arg = args[1];
                return suggestions.stream().filter(suggestion -> suggestion.startsWith(arg))
                        .collect(Collectors.toList());
            }
        } else if((subcommand.equals("ips-for-id") && checkPlayerPermission(sender, "ips-for-id"))
                || (subcommand.equals("add-id-for-ip") && checkPlayerPermission(sender, "add-id-for-ip"))
                || (subcommand.equals("del-id-for-ip") && checkPlayerPermission(sender, "del-id-for-ip"))) {
            if(args.length == 2) {
                final String arg = args[1];
                return Arrays.stream(playerList.getOnlinePlayers())
                        .map(DynmapPlayer::getName)
                        .filter(name -> name.startsWith(arg))
                        .collect(Collectors.toList());
            }
        } else if(subcommand.equals("help")) {
            if(args.length == 2) {
                return getSubcommandSuggestions(sender, "dynmap", args[1]);
            }
        }

        return Collections.emptyList();
    }

    public boolean checkPlayerPermission(DynmapCommandSender sender, String permission) {
        if (!(sender instanceof DynmapPlayer) || sender.isOp()) {
            return true;
        } else if (!sender.hasPrivilege(permission.toLowerCase())) {
            sender.sendMessage(noPermissionMsg);
            return false;
        }
        return true;
    }
    
    public boolean checkPermission(String player, String permission) {
        return getServer().checkPlayerPermission(player, permission);
    }

    public ConfigurationNode getWorldConfiguration(DynmapWorld world) {
        String wname = world.getName();
        ConfigurationNode finalConfiguration = new ConfigurationNode();
        finalConfiguration.put("name", wname);
        finalConfiguration.put("title", world.getTitle());
        
        ConfigurationNode worldConfiguration = getWorldConfigurationNode(wname);
        if (worldConfiguration.isEmpty()) {
            for (String alias : world.getWorldAliases()) {
                worldConfiguration = getWorldConfigurationNode(alias);
                if (!worldConfiguration.isEmpty()) {
                    Log.info("Using legacy world configuration '" + alias + "' for '" + wname + "'");
                    break;
                }
            }
        }
        
        // Get the template.
        ConfigurationNode templateConfiguration = null;
        if (worldConfiguration != null) {
            String templateName = worldConfiguration.getString("template");
            if (templateName != null) {
                templateConfiguration = getTemplateConfigurationNode(templateName);
            }
        }
        
        // Template not found, using default template.
        if (templateConfiguration == null) {
            templateConfiguration = getDefaultTemplateConfigurationNode(world);
        }
        
        // Merge the finalConfiguration, templateConfiguration and worldConfiguration.
        finalConfiguration.extend(templateConfiguration);
        finalConfiguration.extend(worldConfiguration);
        
        Log.verboseinfo("Configuration of world " + world.getName());
        for(Map.Entry<String, Object> e : finalConfiguration.entrySet()) {
            Log.verboseinfo(e.getKey() + ": " + e.getValue());
        }
        /* Update world_config with final */
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        if(worlds == null) {
            worlds = new ArrayList<Map<String,Object>>();
            world_config.put("worlds", worlds);
        }
        boolean did_upd = false;
        for(int idx = 0; idx < worlds.size(); idx++) {
            Map<String,Object> m = worlds.get(idx);
            if(wname.equals(m.get("name"))) {
                worlds.set(idx, finalConfiguration);
                did_upd = true;
                break;
            }
        }
        if(!did_upd)
            worlds.add(finalConfiguration);
                
        return finalConfiguration;
    }
    
    ConfigurationNode getDefaultTemplateConfigurationNode(DynmapWorld world) {
        String environmentName = world.getEnvironment();
        if(deftemplatesuffix.length() > 0) {
            if(!Arrays.asList(defaultTemplates).contains(deftemplatesuffix)) {
                Log.warning("Not using a default defined template, worlds might not be accessible.");
            }
            environmentName += "-" + deftemplatesuffix;
        }
        Log.verboseinfo("Using environment as template: " + environmentName);
        return getTemplateConfigurationNode(environmentName);
    }
    
    private ConfigurationNode getWorldConfigurationNode(String worldName) {
        for(ConfigurationNode worldNode : world_config.getNodes("worlds")) {
            if (worldName.equals(worldNode.getString("name"))) {
                return worldNode;
            }
        }
        return new ConfigurationNode();
    }
    
    ConfigurationNode getTemplateConfigurationNode(String templateName) {
        ConfigurationNode templatesNode = configuration.getNode("templates");
        if (templatesNode != null) {
            return templatesNode.getNode(templateName);
        }
        return null;
    }
    
    
    public String getWebPath() {
        return webpath;
    }
    
    public static void setIgnoreChunkLoads(boolean ignore) {
        ignore_chunk_loads = ignore;
    }

    /** Resolve a YAML configuration, preferring the new extension while retaining the legacy one. */
    public static File getYamlConfigurationFile(File directory, String name) {
        File yaml = new File(directory, name + ".yaml");
        File txt = new File(directory, name + ".txt");
        if (yaml.exists()) {
            if (txt.exists()) {
                Log.warning("Both " + yaml.getPath() + " and " + txt.getPath() + " exist; using " + yaml.getName());
            }
            return yaml;
        }
        return txt.exists() ? txt : yaml;
    }

    private void updateDefaultConfigurationTemplate() {
        try (InputStream input = getClass().getResourceAsStream("/" + MAIN_CONFIGURATION_FILE)) {
            if (input == null) {
                throw new IOException("Missing embedded " + MAIN_CONFIGURATION_FILE);
            }
            writeDefaultConfigurationTemplate(dataDirectory.toPath().resolve("configuration.default.yaml"),
                    plugin_ver, input.readAllBytes());
        } catch (IOException exception) {
            Log.warning("Unable to update configuration.default.yaml: " + exception.getMessage());
        }
    }

    static void writeDefaultConfigurationTemplate(Path target, String buildVersion, byte[] defaults) throws IOException {
        String header = "# AirMap " + buildVersion + " - default configuration reference\n"
                + "# Automatically updated; this file is for comparison only and is not loaded.\n"
                + "# Put your own settings in configuration.yaml (or existing configuration.txt).\n\n";
        byte[] content = (header + new String(defaults, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        if (Files.exists(target) && Arrays.equals(Files.readAllBytes(target), content)) {
            return;
        }
        Path temporary = Files.createTempFile(target.getParent(), "configuration.default.", ".tmp");
        try {
            Files.write(temporary, content);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    /* Uses resource to create default file, if file does not yet exist */
    public boolean createDefaultFileFromResource(String resourcename, File deffile) {
        if(deffile.canRead())
            return true;
        Debug.debug(deffile.getPath() + " not found - creating default");
        InputStream in = getClass().getResourceAsStream(resourcename);
        if(in == null) {
            Log.severe("Unable to find default resource - " + resourcename);
            return false;
        }
        else {
            FileOutputStream fos = null;
            try {
                fos = new FileOutputStream(deffile);
                byte[] buf = new byte[512];
                int len;
                while((len = in.read(buf)) > 0) {
                    fos.write(buf, 0, len);
                }
            } catch (IOException iox) {
                Log.severe("ERROR creatomg default for " + deffile.getPath());
                return false;
            } finally {
                if(fos != null)
                    try { fos.close(); } catch (IOException iox) {}
                if(in != null)
                    try { in.close(); } catch (IOException iox) {}
            }
            return true;
        }
    }

    /*
     * Update if new version
     */
    public boolean updateVersionUsingDefaultResource(String resourcename, File deffile) {
        InputStream in = getClass().getResourceAsStream(resourcename);
        if(in == null) {
            Log.severe("Unable to find resource - " + resourcename);
            return false;
        }
        if(deffile.canRead() == false) {    /* Doesn't exist? */
            return createDefaultFileFromResource(resourcename, deffile);
        }
        /* Load default from resource */
        ConfigurationNode def_fc = new ConfigurationNode(in);
        /* Load existing from file */
        ConfigurationNode fc = new ConfigurationNode(deffile);
        fc.load();
        if (fc.getString("version", "").equals(def_fc.getString("version", ""))) {
            return true;
        }
        deffile.delete();
        return createDefaultFileFromResource(resourcename, deffile);
    }
    /*
     * Add in any missing sections to existing file, using resource
     */
    public boolean updateUsingDefaultResource(String resourcename, File deffile, String basenode) {
        InputStream in = getClass().getResourceAsStream(resourcename);
        if(in == null) {
            Log.severe("Unable to find resource - " + resourcename);
            return false;
        }
        if(deffile.canRead() == false) {    /* Doesn't exist? */
            return createDefaultFileFromResource(resourcename, deffile);
        }
        /* Load default from resource */
        ConfigurationNode def_fc = new ConfigurationNode(in);
        /* Load existing from file */
        ConfigurationNode fc = new ConfigurationNode(deffile);
        fc.load();
        /* Now, get the list associated with the base node default */
        List<Map<String,Object>> existing = fc.getMapList(basenode);
        Set<String> existing_names = new HashSet<String>();
        /* Make map, indexed by 'name' in map */
        if(existing != null) {
            for(Map<String,Object> m : existing) {
                Object name = m.get("name");
                if(name instanceof String)
                    existing_names.add((String)name);
            }
        }
        boolean did_update = false;
        /* Now, loop through defaults, and see if any are missing */
        List<Map<String,Object>> defmaps = def_fc.getMapList(basenode);
        if(defmaps != null) {
            for(Map<String,Object> m : defmaps) {
                Object name = m.get("name");
                if(name instanceof String) {
                    /* If not an existing one, need to add it */
                    if(existing_names.contains((String)name) == false) {
                        existing.add(m);
                        did_update = true;
                    }
                }
            }
        }
        /* If we did update, save existing */
        if(did_update) {
            fc.put(basenode, existing);
            fc.save(deffile);
            Log.info("Updated file " + deffile.getPath());
        }
        return true;
    }
    

    /**
     * ** This is the public API for other plugins to use for accessing the Marker API **
     * This method can return null if the 'markers' component has not been configured - 
     * a warning message will be issued to the server.log in this event.
     * 
     * @return MarkerAPI, or null if not configured
     */
    public MarkerAPI getMarkerAPI() {
        if(markerapi == null) {
            Log.warning("Marker API has been requested, but is not enabled. Uncomment or add the 'markers' component to configuration.yaml (or legacy configuration.txt).");
        }
        return markerapi;
    }
    public boolean markerAPIInitialized() {
        return (markerapi != null);
    }
    /**
     * Send generic message to all web users
     * @param sender - label for sender of message ("[&lt;sender&gt;] message") - if null, no from notice
     * @param msg - message to be sent
     * @return true if successful
     */
    public boolean sendBroadcastToWeb(String sender, String msg) {
        if(mapManager != null) {
            mapManager.pushUpdate(new Client.ChatMessage("plugin", sender, "", msg, ""));
            return true;
        }
        return false;
    }
    /**
     * Register markers API - used by component to supply marker API to plugin
     * @param api - marker API
     */
    public void registerMarkerAPI(MarkerAPIImpl api) {
        markerapi = api;
    }
    /*
     * Pause full/radius render processing
     * @param dopause - true to pause, false to unpause
     */
    public void setPauseFullRadiusRenders(boolean dopause) {
        mapManager.setPauseFullRadiusRenders(dopause);
    }
    /*
     * Test if full renders are paused
     * @return true if paused
     */
    public boolean getPauseFullRadiusRenders() {
        return mapManager.getPauseFullRadiusRenders();
    }
    /*
     * Pause update render processing
     * @param dopause - true to pause, false to unpause
     */
    public void setPauseUpdateRenders(boolean dopause) {
        mapManager.setPauseUpdateRenders(dopause);
    }
    /*
     * Test if update renders are paused
     * @return true if paused
     */
    public boolean getPauseUpdateRenders() {
        return mapManager.getPauseUpdateRenders();
    }

    public void setPlayerVisiblity(String player, boolean is_visible) {
        playerList.setVisible(player, is_visible);
    }

    public boolean getPlayerVisbility(String player) {
        return playerList.isVisiblePlayer(player);
    }

    public void assertPlayerInvisibility(String player, boolean is_invisible, String plugin_id) {
        playerList.assertInvisiblilty(player, is_invisible, plugin_id);
    }

    public void assertPlayerVisibility(String player, boolean is_visible, String plugin_id) {
        playerList.assertVisiblilty(player, is_visible, plugin_id);
    }

    public void postPlayerMessageToWeb(String playerid, String playerdisplay, String message) {
        if(playerdisplay == null) playerdisplay = playerid;
        if(mapManager != null)
            mapManager.pushUpdate(new Client.ChatMessage("player", "", playerdisplay, message, playerid));
    }

    public void postPlayerJoinQuitToWeb(String playerid, String playerdisplay, boolean isjoin) {
        if(playerdisplay == null) playerdisplay = playerid;
        if((mapManager != null) && (playerList != null) && (playerList.isVisiblePlayer(playerid))) {
            if(isjoin)
                mapManager.pushUpdate(new Client.PlayerJoinMessage(playerdisplay, playerid));
            else
                mapManager.pushUpdate(new Client.PlayerQuitMessage(playerdisplay, playerid));
        }
    }

    public String getDynmapCoreVersion() {
        return version;
    }

    public String getDynmapPluginVersion() {
        return plugin_ver;
    }

    public String getMariaDbDriverVersion() {
        return mariaDbDriverVersion;
    }

    public int triggerRenderOfBlock(String wid, int x, int y, int z) {
        if(mapManager != null)
            mapManager.touch(wid, x, y, z, "api");
        return 0;
    }
    
    public int triggerRenderOfVolume(String wid, int minx, int miny, int minz, int maxx, int maxy, int maxz) {
        if(mapManager != null) {
            if((minx == maxx) && (miny == maxy) && (minz == maxz))
                mapManager.touch(wid, minx, miny, minz, "api");
            else
                mapManager.touchVolume(wid, minx, miny, minz, maxx, maxy, maxz, "api");
        }
        return 0;
    }    

    public boolean isTrigger(String s) {
        return enabledTriggers.contains(s);
    }
    
    public DynmapWorld getWorld(String wid) {
        if(mapManager != null)
            return mapManager.getWorld(wid);
        return null;
    }
    
    /* Called by plugin when world loaded */
    public boolean processWorldLoad(DynmapWorld w) {
        boolean activated = true;
        if(mapManager.getWorld(w.getName()) == null) {
            updateConfigHashcode();
            activated = mapManager.activateWorld(w);
        }
        else {
            mapManager.loadWorld(w);
        }
        return activated;
    }
    
    /* Called by plugin when world unloaded */
    public boolean processWorldUnload(DynmapWorld w) {
        boolean done = false;
        if(mapManager.getWorld(w.getName()) != null) {
           mapManager.unloadWorld(w);
           done = true;
        }
        return done;
    }
    
    /* Enable/disable world */
    public boolean setWorldEnable(String wname, boolean isenab) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        for(Map<String,Object> m : worlds) {
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                m.put("enabled", isenab);
                return true;
            }
        }
        /* If not found, and disable, add disable node */
        if(isenab == false) {
            Map<String,Object> newworld = new LinkedHashMap<String,Object>();
            newworld.put("name", wname);
            newworld.put("enabled", isenab);
        }
        return true;
    }
    public boolean setWorldZoomOut(String wname, int xzoomout) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        for(Map<String,Object> m : worlds) {
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                m.put("extrazoomout", xzoomout);
                return true;
            }
        }
        return false;
    }
    public boolean setWorldTileUpdateDelay(String wname, int tud) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        for(Map<String,Object> m : worlds) {
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                if(tud > 0)
                    m.put("tileupdatedelay", tud);
                else
                    m.remove("tileupdatedelay");
                return true;
            }
        }
        return false;
    }
    public boolean setWorldCenter(String wname, DynmapLocation loc) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        for(Map<String,Object> m : worlds) {
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                if(loc != null) {
                    Map<String,Object> c = new LinkedHashMap<String,Object>();
                    c.put("x", loc.x);
                    c.put("y", loc.y);
                    c.put("z", loc.z);
                    m.put("center", c);
                }
                else {
                    m.remove("center");
                }
                return true;
            }
        }
        return false;
    }
    public boolean setWorldOrder(String wname, int order) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        ArrayList<Map<String,Object>> newworlds = new ArrayList<Map<String,Object>>(worlds);

        Map<String,Object> w = null;
        for(Map<String,Object> m : worlds) {
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                w = m;
                newworlds.remove(m);   /* Remove from list */
                break;
            }
        }
        if(w != null) { /* If found it, add back at right pount */
            if(order >= newworlds.size()) {    /* At end? */
                newworlds.add(w);
            }
            else {
                newworlds.add(order, w);
            }
            world_config.put("worlds", newworlds);
            return true;
        }
        return false;
    }
    
    public boolean updateWorldConfig(DynmapWorld w) {
        ConfigurationNode cn = w.saveConfiguration();
        return replaceWorldConfig(w.getName(), cn);
    }

    public boolean replaceWorldConfig(String wname, ConfigurationNode cn) {
        wname = DynmapWorld.normalizeWorldName(wname);
        List<Map<String,Object>> worlds = world_config.getMapList("worlds");
        if(worlds == null) {
            worlds = new ArrayList<Map<String,Object>>();
            world_config.put("worlds", worlds);
        }
        for(int i = 0; i < worlds.size(); i++) {
            Map<String,Object> m = worlds.get(i);
            String wn = (String)m.get("name");
            if((wn != null) && (wn.equals(wname))) {
                worlds.set(i, cn.entries);  /* Replace */
                return true;
            }
        }
        return false;
    }
    
    public boolean saveWorldConfig() {
        boolean rslt = world_config.save();    /* Save world config */
        updateConfigHashcode(); /* Update config hashcode */
        return rslt;
    }
    
    /* Refresh world config */
    public boolean refreshWorld(String wname) {
        wname = DynmapWorld.normalizeWorldName(wname);
        saveWorldConfig();
        if(mapManager != null) {
            mapManager.deactivateWorld(wname);  /* Clean it up */
            DynmapWorld w = getServer().getWorldByName(wname);  /* Get new instance */
            if(w != null)
                mapManager.activateWorld(w);    /* And activate it again */
        }
        return true;
    }
    
    /* Load core version */
    private void loadVersion() {
        InputStream in = getClass().getResourceAsStream("/core.yml");
        if(in == null)
            return;
        Yaml yaml = new Yaml();
        @SuppressWarnings("unchecked")
        Map<String,Object> val = (Map<String,Object>)yaml.load(in);
        if(val != null) {
            version = (String)val.get("version");
            dynmapCompatibilityVersion = (String)val.getOrDefault("dynmap-compatibility-version", "unknown");
            airMapVersion = (String)val.getOrDefault("airmap-version", "unknown");
            airMapBuild = (String)val.getOrDefault("airmap-build", "local");
            webAssetId = (String) val.getOrDefault("web-assets", "");
            airMapRevision = (String)val.getOrDefault("airmap-revision", "unknown");
            mariaDbDriverVersion = (String)val.getOrDefault("mariadb-driver-version", "unknown");
        }
    }
    
    public int getSnapShotCacheSize() { return snapshotcachesize; }

    public boolean useSoftRefInSnapShotCache() { return snapshotsoftref; }

    public String getDefImageFormat() { return def_image_format; }

    /**
     * Disable chat message processing (used by mods that will handle sending chat to the web themselves, via sendBroadcastToWeb()
     * @param disable - if true, suppress internal chat-to-web messages
     */
    public boolean setDisableChatToWebProcessing(boolean disable) {
        boolean prev = disable_chat_to_web;
        disable_chat_to_web = disable;
        return prev;
    }
    
    String getAccessPHP(boolean wrap) {
        return WebAuthManager.getDisabledAccessPHP(this, wrap);
    }

    public boolean testIfPlayerVisibleToPlayer(String player, String player_to_see) {
        player = player.toLowerCase();
        player_to_see = player_to_see.toLowerCase();
        /* Can always see self */
        if(player.equals(player_to_see)) return true;
        /* If player is hidden, that is dominant */
        if(getPlayerVisbility(player_to_see) == false) return false;
        /* Check if player has see-all permission */
        if(checkPermission(player, "playermarkers.seeall")) return true;
        if(markerapi != null) {
            return markerapi.testIfPlayerVisible(player, player_to_see);
        }
        return false;
    }
    public Set<String> getPlayersVisibleToPlayer(String player) {
        if(markerapi != null)
            return markerapi.getPlayersVisibleToPlayer(player);
        else
            return Collections.singleton(player.toLowerCase());
    }
    /**
     * Test if player position/information is protected on map view
     * @return true if protected, false if visible to guests and all players
     */
    public boolean testIfPlayerInfoProtected() {
        return false; // Removed
    }

    public int getMaxPlayers() {
        return server.getMaxPlayers();
    }
    public int getCurrentPlayers() {
        return server.getCurrentPlayers();
    }
    
    public String getDynmapPluginPlatform() {
        return platform;
    }
    public String getDynmapPluginPlatformVersion() {
        return platformVersion;
    }
    
    public static boolean deleteDirectory(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().equals(".") || f.getName().equals("..")) continue;
                if (f.isDirectory()) {
                    deleteDirectory(f);
                }
                else if(f.isFile()) {
                    f.delete();
                }
            }
        }
        return dir.delete();
    }
    private void updateStaticWebToStorage() {
        if(jarfile == null) return;
        // If doing update and web path update is disabled, send warning
        if (!this.updatewebpathfiles) {
        	return;
        }
        Log.info("Publishing web files to storage");
        /* Open JAR as ZIP */
        ZipFile zf = null;
        InputStream ins = null;
        byte[] buf = new byte[2048];
        String n = null;
        try {
            zf = new ZipFile(jarfile);
            Enumeration<? extends ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                ZipEntry ze = e.nextElement();
                n = ze.getName();
                if (!n.startsWith("extracted/web/")) {
                	continue;
                }
                n = n.substring("extracted/web/".length());
                if (MAIN_WEB_INDEX_FILE.equals(n)) {
                    continue;
                }
                // If file is going to web path, redirect it to the configured web
                if (ze.isDirectory()) {
                    continue;
                }
                try {
	                ins = zf.getInputStream(ze);
	                BufferOutputStream buffer = new BufferOutputStream();
                    int len;
                    while ((len = ins.read(buf)) >= 0) {
                    	buffer.write(buf,  0,  len);
                    }
	                defaultStorage.setStaticWebFile(n, buffer);
            	} catch(IOException io) {
                    Log.severe("Error updating file in storage - " + n, io);                		
            	} finally {
            		if (ins != null) {
            			ins.close();
            			ins = null;
            		}
            	}
            }
        } catch (IOException iox) {
            Log.severe("Error extracting file - " + n);
        } finally {
            if (ins != null) {
                try { ins.close(); } catch (IOException iox) {}
                ins = null;
            }
            if (zf != null) {
                try { zf.close(); } catch (IOException iox) {}
                zf = null;
            }
        }
    }

    private void updateExtractedFiles() {
        if(jarfile == null) return;
        boolean extractionSuccessful = true;
        File df = this.getDataFolder();
        if(df.exists() == false) df.mkdirs();
        File ver = new File(df, "version.txt");
        File wpath = this.getFile(this.getWebPath());
        File webver = new File(wpath, "version.txt");
        String prevver = "1.6";
        String prevwebver = "1.6";
        if (ver.exists()) {
            Reader ir = null;
            try {
                ir = new FileReader(ver);
                prevver = "";
                int c;
                while((c = ir.read()) >= 0) {
                    prevver += (char)c;
                }
            } catch (IOException iox) {
            } finally {
                if(ir != null) {
                    try { ir.close(); } catch (IOException iox) {}
                }
            }
        }
        if (webver.exists()) {
            Reader ir = null;
            try {
                ir = new FileReader(webver);
                prevwebver = "";
                int c;
                while((c = ir.read()) >= 0) {
                    prevwebver += (char)c;
                }
            } catch (IOException iox) {
            } finally {
                if(ir != null) {
                    try { ir.close(); } catch (IOException iox) {}
                }
            }
        }
        String curver = this.getDynmapCoreVersion();
        File bundledMariaDbDriver = new File(df, "drivers/mariadb-java-client-" + mariaDbDriverVersion + ".jar");
        Path webRoot = wpath.toPath();
        Path webBackups = df.toPath().toAbsolutePath().normalize().resolve("web-backups");
        Path realWebRoot = webRoot.toAbsolutePath().normalize();
        if (webBackups.startsWith(realWebRoot)) {
            webBackups = realWebRoot.resolveSibling(realWebRoot.getFileName() + "-backups");
        }
        byte[] bundledIndex = null;
        if (updatewebpathfiles) {
            try (InputStream input = getClass().getResourceAsStream("/extracted/web/index.html")) {
                if (input == null) throw new IOException("Missing bundled web index");
                bundledIndex = input.readAllBytes();
            } catch (IOException failure) {
                Log.severe("Cannot read bundled web index", failure);
                return;
            }
        }
        if (updatewebpathfiles) {
            try {
                migrateWebScripts(webRoot);
            } catch (IOException failure) {
                Log.severe("Cannot migrate the web script directory in " + webRoot, failure);
                return;
            }
        }
        String moduleDirectory = "system-" + webAssetId;
        if (!isVersionUpdate(prevver, prevwebver, curver) && !curver.endsWith("-Dev") && bundledMariaDbDriver.isFile()) {
            try {
                if (!updatewebpathfiles || (matchesWebIndex(webRoot.resolve(MAIN_WEB_INDEX_FILE), bundledIndex)
                        && hasCompleteWebModuleTree(jarfile, webRoot, moduleDirectory))) {
                    if (updatewebpathfiles) retireLegacyWebFiles(webRoot, webBackups, moduleDirectory);
                    return;
                }
            } catch (IOException failure) {
                Log.severe("Cannot verify installed web assets", failure);
                return;
            }
        }
        // If doing update and web path update is disabled, send warning
        if (!this.updatewebpathfiles) {
        	Log.warning("Update of web interface is disabled, and update is available - UI may not function without updates");
        }
        /* Get deleted file list */
        InputStream in = getClass().getResourceAsStream("/deleted.txt");
        if (in != null) {
            try {
                BufferedReader br = new BufferedReader(new InputStreamReader(in));
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.length() == 0) continue;
                    if (line.startsWith("#")) continue;
                    if (MAIN_CONFIGURATION_FILE.equals(line) || LEGACY_MAIN_CONFIGURATION_FILE.equals(line)) {
                        continue;
                    }
                    if (MAIN_WEB_INDEX_PATH.equals(line) || (!updatewebpathfiles && line.startsWith("web/"))
                            || line.equals("web/old_js") || line.startsWith("web/old_js/")
                            || line.startsWith("web/old_js.") || line.equals("web/" + WEB_SCRIPT_MIGRATION_MARKER)) {
                        continue;
                    }
                    File newfile = new File(df, line);
                    newfile.delete();
                }
            } catch (IOException iox) {
                Log.warning("Exception while processing deleted files - " + iox.getMessage());
            } finally {
                try { in.close(); } catch (IOException x) {}
            }
        }
        /* Open JAR as ZIP */
        ZipFile zf = null;
        FileOutputStream fos = null;
        InputStream ins = null;
        byte[] buf = new byte[2048];
        String n = null;
        try {
            File f;
            zf = new ZipFile(jarfile);
            Enumeration<? extends ZipEntry> e = zf.entries();
            while (e.hasMoreElements()) {
                ZipEntry ze = e.nextElement();
                n = ze.getName();
                if (!n.startsWith("extracted/")) {
                	continue;
                }
                n = n.substring("extracted/".length());
                if (MAIN_CONFIGURATION_FILE.equals(n) || LEGACY_MAIN_CONFIGURATION_FILE.equals(n)) {
                    continue;
                }
                // If file is going to web path, redirect it to the configured web
                if (n.startsWith("web/")) {
                	// Don't update unless we are allowed to
                	if (!updatewebpathfiles) {
                		continue;
                	}
            		f = new File(wpath, n.substring("web/".length()));
                    if (MAIN_WEB_INDEX_PATH.equals(n)) continue;
                    if (("web/" + WEB_OVERRIDE_CSS).equals(n) && Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
                }
                else {
                	f = new File(df, n);
                }
                if(ze.isDirectory()) {
                    f.mkdirs();
                }
                else {
                	try {
	                    f.getParentFile().mkdirs();
	                    if (n.startsWith("web/css/") && f.isFile()) {
	                        try (InputStream bundled = zf.getInputStream(ze)) {
	                            if (!Arrays.equals(Files.readAllBytes(f.toPath()), bundled.readAllBytes())) {
	                                backupWebFile(f.toPath(), webBackups.resolve("styles").resolve(f.getName()));
	                            }
	                        }
	                    }
	                    if (n.startsWith("drivers/") || n.startsWith("web/css/")) {
	                        extractFileAtomically(zf, ze, f, n.startsWith("web/"));
	                        continue;
	                    }
	                    fos = new FileOutputStream(f);
	                    ins = zf.getInputStream(ze);
	                    int len;
	                    while ((len = ins.read(buf)) >= 0) {
	                        fos.write(buf,  0,  len);
	                    }
                	} catch(IOException io) {
                        extractionSuccessful = false;
                        Log.severe("Error updating file - " + f.getPath(), io);                		
                	} finally {
                		if (ins != null) {
                			ins.close();
                			ins = null;
                		}
                		if (fos != null) {
                			fos.close();
                			fos = null;
                		}
                	}
                }
            }
        } catch (IOException iox) {
            extractionSuccessful = false;
            Log.severe("Error extracting file - " + n);
        } finally {
            if (ins != null) {
                try { ins.close(); } catch (IOException iox) {}
                ins = null;
            }
            if (fos != null) {
                try { fos.close(); } catch (IOException iox) {}
                fos = null;
            }
            if (zf != null) {
                try { zf.close(); } catch (IOException iox) {}
                zf = null;
            }
        }

        if (extractionSuccessful && updatewebpathfiles) {
            try {
                installWebIndex(webRoot.resolve(MAIN_WEB_INDEX_FILE), bundledIndex, webBackups);
                retireLegacyWebFiles(webRoot, webBackups, moduleDirectory);
            } catch (IOException failure) {
                extractionSuccessful = false;
                Log.severe("Unable to finish web migration in " + webRoot, failure);
            }
        }

        if (!extractionSuccessful) {
            Log.severe("Extracted file update was incomplete; version markers were not updated");
            return;
        }

        /* Finally, write new version cookie to both data folder and web folder*/
        Writer out = null;
        try {
            out = new FileWriter(ver);
            out.write(this.getDynmapCoreVersion());
        } catch (IOException iox) {
        } finally {
            if(out != null) {
                try { out.close(); } catch (IOException iox) {}
            }
        }
        if (this.updatewebpathfiles) {
	        try {
	            out = new FileWriter(webver);
	            out.write(this.getDynmapCoreVersion());
	        } catch (IOException iox) {
	        } finally {
	            if(out != null) {
	                try { out.close(); } catch (IOException iox) {}
	            }
	        }
	        Log.info("Extracted files upgraded");
        }
        else {
            Log.info("Extracted files upgraded (excluding webpath files)");
        }
    }

    private static void extractFileAtomically(ZipFile zipFile, ZipEntry entry, File destination, boolean publicWebFile) throws IOException {
        Path target = destination.toPath();
        Path temporary = Files.createTempFile(target.getParent(), destination.getName(), ".tmp");
        try {
            try (InputStream input = zipFile.getInputStream(entry)) {
                Files.copy(input, temporary, StandardCopyOption.REPLACE_EXISTING);
            }
            if (publicWebFile) setWebFilePermissions(temporary, target);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static void migrateWebScripts(Path webRoot) throws IOException {
        Path marker = webRoot.resolve(WEB_SCRIPT_MIGRATION_MARKER);
        if (Files.exists(marker, LinkOption.NOFOLLOW_LINKS)) return;

        Files.createDirectories(webRoot);
        Path scripts = webRoot.resolve("js");
        if (Files.exists(scripts, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(scripts)) throw new IOException("Web script path is not a directory: " + scripts);
            Path backup = webRoot.resolve("old_js");
            for (int suffix = 1; Files.exists(backup, LinkOption.NOFOLLOW_LINKS); suffix++) {
                backup = webRoot.resolve("old_js." + suffix);
            }
            Files.move(scripts, backup);
            Log.info("Migrated AirMap web scripts. Previous js directory saved at " + backup.toAbsolutePath());
        }

        // Record the move before extraction so a retry never backs up a partially installed module tree.
        Files.createFile(marker);
        Files.createDirectory(scripts);
    }

    static boolean hasCompleteWebModuleTree(File archive, Path webRoot, String moduleDirectory) throws IOException {
        String webPrefix = "extracted/web/";
        String modulePrefix = webPrefix + "js/" + moduleDirectory + "/";
        try (ZipFile zip = new ZipFile(archive)) {
            if (zip.getEntry(modulePrefix + "main.js") == null) return false;
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(modulePrefix)) continue;
                Path installed = webRoot.resolve(entry.getName().substring(webPrefix.length()));
                if (!Files.isRegularFile(installed) || Files.size(installed) != entry.getSize()) return false;
            }
        }
        return true;
    }

    private static boolean matchesWebIndex(Path index, byte[] bundled) throws IOException {
        return Files.isRegularFile(index, LinkOption.NOFOLLOW_LINKS)
                && Arrays.equals(Files.readAllBytes(index), bundled);
    }

    static void installWebIndex(Path index, byte[] bundled, Path backups) throws IOException {
        if (matchesWebIndex(index, bundled)) return;
        Files.createDirectories(index.getParent());
        if (Files.exists(index, LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isRegularFile(index)) throw new IOException("Web index is not a regular file: " + index);
            backupWebFile(index, backups.resolve("index"));
        }
        writeWebFileAtomically(index, bundled);
    }

    static void writeWebFileAtomically(Path file, byte[] content) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), file.getFileName().toString(), ".tmp");
        try {
            Files.write(temporary, content);
            setWebFilePermissions(temporary, file);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void setWebFilePermissions(Path temporary, Path destination) throws IOException {
        if (Files.getFileStore(temporary).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(temporary, Files.exists(destination)
                    ? Files.getPosixFilePermissions(destination) : PosixFilePermissions.fromString("rw-r--r--"));
        }
    }

    static void retireLegacyWebFiles(Path webRoot, Path backups, String activeModuleDirectory) throws IOException {
        for (String name : LEGACY_WEB_FILES) {
            retireWebFile(webRoot, backups, webRoot.resolve(name));
        }
        Path scriptDirectory = webRoot.resolve("js");
        if (!Files.isDirectory(scriptDirectory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var files = Files.newDirectoryStream(scriptDirectory)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (SYSTEM_MODULE_DIRECTORY.matcher(name).matches() && !name.equals(activeModuleDirectory)
                        && Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)
                        && Files.isRegularFile(file.resolve("main.js"), LinkOption.NOFOLLOW_LINKS)) {
                    try (var descendants = Files.walk(file)) {
                        for (Path entry : descendants.sorted(Comparator.reverseOrder()).toList()) {
                            if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                                try {
                                    Files.delete(entry);
                                } catch (DirectoryNotEmptyException ignored) {
                                    // Leave directories containing links or other unmanaged entries.
                                }
                            } else {
                                retireWebFile(webRoot, backups, entry);
                            }
                        }
                    }
                }
            }
        }
    }

    private static void retireWebFile(Path webRoot, Path backups, Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) return;
        backupWebFile(file, backups.resolve("retired").resolve(webRoot.relativize(file)));
        Files.delete(file);
    }

    private static void backupWebFile(Path file, Path destination) throws IOException {
        Files.createDirectories(destination);
        try (var previous = Files.newDirectoryStream(destination, "*.bak")) {
            for (Path backup : previous) {
                if (Files.mismatch(file, backup) == -1) return;
            }
        }
        Path backup = Files.createTempFile(destination, file.getFileName() + "-", ".bak");
        try {
            try (InputStream input = Files.newInputStream(file); OutputStream output = Files.newOutputStream(backup)) {
                input.transferTo(output);
            }
        } catch (IOException failure) {
            Files.deleteIfExists(backup);
            throw failure;
        }
    }

    static boolean isVersionUpdate(String dataVersion, String webVersion, String currentVersion) {
        return !dataVersion.equals(currentVersion) || !webVersion.equals(currentVersion);
    }

    // Server thread tick : nominally, once per 20 Hz tick
    public void serverTick(double tps) {
        if (this.mapManager != null) {
            this.mapManager.updateTPS(tps);
        }
    }
    
    public int getMaxTickUseMS() {
        return perTickLimit;
    }
    public boolean dumpMissingBlocks() {
        return dumpMissing;
    }
    // Notice that server has finished starting (needed for forge, which starts dynmap before full server is running)
    public void serverStarted() {
        events.<Object>trigger("server-started", null);
    }
    // Normalize ID (strip out submods)
    public String getNormalizedModID(String mod) {
        int idx = mod.indexOf('|');
        if (idx > 0) mod = mod.substring(0, idx);
        return mod;
    }
    // Add mod block IDs to value map
    public void addModBlockItemIDs(String mod, Map<String, Integer> modvals) {
        mod = getNormalizedModID(mod);
        for (String k : blockmap.keySet()) {
            String[] ks = k.split(":", 2);
            if (ks.length != 2) continue;
            int id = blockmap.get(k);
            ks[0] = getNormalizedModID(ks[0]);
            if (mod.equals(ks[0])) {
                modvals.put("%" + ks[1], id);
            }
        }
        for (String k : itemmap.keySet()) {
            String[] ks = k.split(":", 2);
            if (ks.length != 2) continue;
            int id = itemmap.get(k);
            ks[0] = getNormalizedModID(ks[0]);
            if (mod.equals(ks[0])) {
                modvals.put("&" + ks[1], id);
            }
        }
    }

    @Override
    public void processSignChange(String material, String world, int x, int y, int z,
            String[] lines, String playerid) {
        DynmapPlayer dp = server.getPlayer(playerid);
        listenerManager.processSignChangeEvent(EventType.SIGN_CHANGE, material, world, x, y, z, lines, dp);
    }
    
    public MapStorage getDefaultMapStorage() {
        return defaultStorage;
    }
}
