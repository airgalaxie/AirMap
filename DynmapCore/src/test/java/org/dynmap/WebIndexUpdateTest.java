package org.dynmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WebIndexUpdateTest {
    @TempDir
    Path root;

    @Test
    void installsTheBundledModuleTreeOnFreshDeployments() throws IOException {
        var index = root.resolve("web/index.html");
        var backups = root.resolve("backups");
        byte[] bundled;
        try (var input = getClass().getResourceAsStream("/extracted/web/index.html")) {
            bundled = input.readAllBytes();
        }

        DynmapCore.installWebIndex(index, bundled, backups);

        String html = Files.readString(index);
        String core;
        try (var input = getClass().getResourceAsStream("/core.yml")) {
            core = new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
        var versions = java.util.regex.Pattern.compile("airmap-version: \"([^\"]+)\"\\s+airmap-build: \"([^\"]+)\"").matcher(core);
        assertTrue(versions.find());
        String build = versions.group(2);
        String id = versions.group(1) + "-" + build;
        var module = java.util.regex.Pattern.compile("js/system-" + java.util.regex.Pattern.quote(id)
                + (build.endsWith("-dirty") ? "-[0-9a-f]{8}" : "") + "/main\\.js").matcher(html);
        assertTrue(module.find());
        String prefix = "/extracted/web/" + module.group().replace("main.js", "");
        assertTrue(getClass().getResource(prefix + "main.js") != null);
        assertTrue(getClass().getResource(prefix + "vendor/leaflet/src/Leaflet.js") != null);
        assertTrue(getClass().getResource(prefix + "vendor/leaflet/LICENSE") != null);
        assertFalse(Files.exists(backups));
    }

    @Test
    void backsUpCustomIndicesAndReplacesThemIdempotently() throws IOException {
        var index = root.resolve("index.html");
        var backups = root.resolve("backups");
        var original = "<script src=\"custom.js\"></script>";
        Files.writeString(index, original);
        var bundled = "<script type=\"module\" src=\"js/system-new/main.js\"></script>";

        DynmapCore.installWebIndex(index, bundled.getBytes(StandardCharsets.UTF_8), backups);
        DynmapCore.installWebIndex(index, bundled.getBytes(StandardCharsets.UTF_8), backups);

        assertEquals(bundled, Files.readString(index));
        try (var files = Files.list(backups.resolve("index"))) {
            var entries = files.toList();
            assertEquals(1, entries.size());
            assertEquals(original, Files.readString(entries.getFirst()));
        }
    }

    @Test
    void leavesTheOldIndexWhenTheBackupCannotBeCreated() throws IOException {
        var index = root.resolve("index.html");
        Files.writeString(index, "original");
        var backups = Files.writeString(root.resolve("backups"), "file");

        assertThrows(IOException.class,
                () -> DynmapCore.installWebIndex(index, "new".getBytes(StandardCharsets.UTF_8), backups));
        assertEquals("original", Files.readString(index));
    }

    @Test
    void retiresOnlyManagedAssetsAndPreservesCustomFiles() throws IOException {
        Path web = Files.createDirectory(root.resolve("web"));
        Path js = Files.createDirectory(web.resolve("js"));
        Path backups = root.resolve("backups");
        String active = "system-" + "0".repeat(64);
        String old = "system-" + "1".repeat(64);
        Path activeModule = Files.writeString(Files.createDirectory(js.resolve(active)).resolve("main.js"), "active");
        Path oldModule = Files.writeString(Files.createDirectory(js.resolve(old)).resolve("main.js"), "old");
        Path custom = Files.writeString(js.resolve("custom.js"), "custom component");
        Path override = Files.writeString(Files.createDirectory(web.resolve("css")).resolve("override.css"), "local CSS");
        Path config = Files.writeString(Files.createDirectory(web.resolve("standalone")).resolve("config.js"), "live config");

        DynmapCore.retireLegacyWebFiles(web, backups, active);
        DynmapCore.retireLegacyWebFiles(web, backups, active);

        assertFalse(Files.exists(oldModule.getParent()));
        assertEquals("active", Files.readString(activeModule));
        assertEquals("custom component", Files.readString(custom));
        assertEquals("local CSS", Files.readString(override));
        assertEquals("live config", Files.readString(config));
    }

    @Test
    void migratesHashAndVersionDirectoriesWithoutRetiringCustomScripts() throws IOException {
        Path js = Files.createDirectories(root.resolve("web/js"));
        Path backups = root.resolve("backups");
        String release = "system-2.6.1-e38e580";
        String dirty = release + "-dirty-8140a737";
        String legacy = "system-" + "a".repeat(64);
        String custom = release + "-custom";
        for (String name : java.util.List.of(legacy, release, dirty, custom)) {
            Files.writeString(Files.createDirectory(js.resolve(name)).resolve("main.js"), name);
        }

        DynmapCore.retireLegacyWebFiles(js.getParent(), backups, dirty);
        assertEquals(dirty, Files.readString(js.resolve(dirty + "/main.js")));
        DynmapCore.retireLegacyWebFiles(js.getParent(), backups, "system-2.6.2-a72bc91");
        for (String name : java.util.List.of(legacy, release, dirty)) {
            assertFalse(Files.exists(js.resolve(name)));
            try (var saved = Files.list(backups.resolve("retired/js/" + name + "/main.js"))) {
                assertEquals(name, Files.readString(saved.findFirst().orElseThrow()));
            }
        }
        assertEquals(custom, Files.readString(js.resolve(custom + "/main.js")));
    }

    @Test
    void extractsTheNewModuleTreeAndKeepsTheOriginalScriptsOnRestart() throws Exception {
        Path web = Files.createDirectory(root.resolve("web"));
        Path originalScripts = Files.createDirectory(web.resolve("js"));
        Files.writeString(originalScripts.resolve("leaflet.js"), "legacy Leaflet");
        Files.writeString(originalScripts.resolve("custom.js"), "local component");
        Files.writeString(web.resolve("index.html"), "legacy index");
        Path existingBackup = Files.createDirectory(web.resolve("old_js"));
        Files.writeString(existingBackup.resolve("map.js"), "earlier backup");

        Path bundledWeb = Path.of(getClass().getResource("/extracted/web/index.html").toURI()).getParent();
        Path archive = root.resolve("adapter.jar");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive));
             var files = Files.walk(bundledWeb)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String resource = bundledWeb.relativize(file).toString().replace(java.io.File.separatorChar, '/');
                zip.putNextEntry(new java.util.zip.ZipEntry("extracted/web/" + resource));
                Files.copy(file, zip);
                zip.closeEntry();
            }
        }

        DynmapCore core = new DynmapCore();
        core.setDataFolder(root.toFile());
        core.setPluginJarFile(archive.toFile());
        var webpath = DynmapCore.class.getDeclaredField("webpath");
        webpath.setAccessible(true);
        webpath.set(core, "web");
        var loadVersion = DynmapCore.class.getDeclaredMethod("loadVersion");
        loadVersion.setAccessible(true);
        loadVersion.invoke(core);
        var extract = DynmapCore.class.getDeclaredMethod("updateExtractedFiles");
        extract.setAccessible(true);
        extract.invoke(core);

        assertEquals(Files.readString(bundledWeb.resolve("index.html")), Files.readString(web.resolve("index.html")));
        String directory;
        try (var scripts = Files.list(bundledWeb.resolve("js"))) {
            directory = scripts.findFirst().orElseThrow().getFileName().toString();
        }
        assertTrue(DynmapCore.hasCompleteWebModuleTree(archive.toFile(), web, directory));
        assertEquals("earlier backup", Files.readString(existingBackup.resolve("map.js")));
        assertEquals("legacy Leaflet", Files.readString(web.resolve("old_js.1/leaflet.js")));
        assertEquals("local component", Files.readString(web.resolve("old_js.1/custom.js")));
        assertFalse(Files.exists(web.resolve("js/leaflet.js")));
        assertFalse(Files.exists(web.resolve("js/custom.js")));

        Files.writeString(web.resolve("js/custom.js"), "updated component");
        extract.invoke(core);

        assertEquals("updated component", Files.readString(web.resolve("js/custom.js")));
        assertEquals("local component", Files.readString(web.resolve("old_js.1/custom.js")));
        assertFalse(Files.exists(web.resolve("old_js.2")));
    }

    @Test
    void movesTheWholeScriptDirectoryOnceIncludingCustomFiles() throws IOException {
        Path web = Files.createDirectory(root.resolve("web"));
        Path js = Files.createDirectory(web.resolve("js"));
        Files.writeString(js.resolve("custom.js"), "old custom");

        DynmapCore.migrateWebScripts(web);
        assertEquals("old custom", Files.readString(web.resolve("old_js/custom.js")));
        assertFalse(Files.exists(js.resolve("custom.js")));

        Files.writeString(js.resolve("main.js"), "new module");
        DynmapCore.migrateWebScripts(web);
        assertEquals("new module", Files.readString(js.resolve("main.js")));
        assertFalse(Files.exists(web.resolve("old_js.1")));
    }

    @Test
    void preservesExistingBackupsAndPicksTheNextFreeName() throws IOException {
        Path web = Files.createDirectory(root.resolve("web"));
        Path js = Files.createDirectory(web.resolve("js"));
        Files.writeString(js.resolve("map.js"), "previous scripts");
        Files.writeString(Files.createDirectory(web.resolve("old_js")).resolve("map.js"), "first backup");
        Files.createDirectory(web.resolve("old_js.1"));

        DynmapCore.migrateWebScripts(web);

        assertEquals("first backup", Files.readString(web.resolve("old_js/map.js")));
        assertEquals("previous scripts", Files.readString(web.resolve("old_js.2/map.js")));
        assertTrue(Files.isDirectory(js));
    }

    @Test
    void freshInstallAndExtractionRetryDoNotCreateABackup() throws IOException {
        Path web = root.resolve("web");
        DynmapCore.migrateWebScripts(web);
        Path js = web.resolve("js");
        assertTrue(Files.isDirectory(js));
        Files.writeString(js.resolve("partial.js"), "partial");

        DynmapCore.migrateWebScripts(web);

        assertFalse(Files.exists(web.resolve("old_js")));
        assertEquals("partial", Files.readString(js.resolve("partial.js")));
    }

    @Test
    void detectsMissingAndTruncatedModulesEvenWhenTheEntryPointExists() throws IOException {
        String directory = "system-" + "0".repeat(64);
        String entry = "js/" + directory + "/main.js";
        String dependency = "js/" + directory + "/vendor/leaflet/src/dom/DomEventUtil.js";
        Path archive = root.resolve("adapter.jar");
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(archive))) {
            for (String path : new String[] {entry, dependency}) {
                zip.putNextEntry(new java.util.zip.ZipEntry("extracted/web/" + path));
                zip.write(new byte[] {1, 2, 3});
                zip.closeEntry();
            }
        }
        Path web = root.resolve("web");
        Files.createDirectories(web.resolve(dependency).getParent());
        Files.write(web.resolve(entry), new byte[] {1, 2, 3});

        assertFalse(DynmapCore.hasCompleteWebModuleTree(archive.toFile(), web, directory));
        Files.write(web.resolve(dependency), new byte[] {1});
        assertFalse(DynmapCore.hasCompleteWebModuleTree(archive.toFile(), web, directory));
        Files.write(web.resolve(dependency), new byte[] {1, 2, 3});
        assertTrue(DynmapCore.hasCompleteWebModuleTree(archive.toFile(), web, directory));
    }

    @Test
    void matchingVersionCookiesAreNotAnUpdateEvenForDevVersions() {
        assertFalse(DynmapCore.isVersionUpdate("3.9-Dev", "3.9-Dev", "3.9-Dev"));
        assertTrue(DynmapCore.isVersionUpdate("3.8", "3.8", "3.9"));
        assertTrue(DynmapCore.isVersionUpdate("3.9", "3.8", "3.9"));
    }
}
