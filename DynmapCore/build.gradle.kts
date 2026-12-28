import java.security.MessageDigest

plugins {
    alias(libs.plugins.shadow)
    id("dynmap.java-conventions")
}

description = "DynmapCore"

val jdbcDrivers = configurations.create("jdbcDrivers") {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

dependencies {
    implementation(project(":DynmapCoreAPI"))
    implementation(libs.snakeYaml)
    implementation(libs.owaspHtmlSanitizer)
    implementation(libs.gson)
    add(jdbcDrivers.name, libs.mariadbJavaClient)
    testImplementation(platform(libs.junitBom))
    testImplementation(libs.junitJupiter)
    testRuntimeOnly(libs.junitPlatformLauncher)
}

tasks.test {
    useJUnitPlatform()
    inputs.property("minecraftResourceTestCache", providers.environmentVariable("AIRMAP_MINECRAFT_TEST_CACHE").orElse(""))
}

tasks {
    processResources {
        val webRoot = layout.projectDirectory.dir("src/main/resources/extracted/web")
        val webInputs = webRoot.asFileTree.matching { include("js/**", "css/**", "index.html", "standalone/MySQL_*.php") }
        val dynmapVersion = libs.versions.dynmap.get()
        val airMapVersion = rootProject.ext.get("airMapVersion").toString()
        val buildNumber = rootProject.ext.get("buildNumber").toString()
        val webVersion = "$airMapVersion-$buildNumber"
        val webAssetId = if (buildNumber.endsWith("-dirty")) {
            val webAssets = MessageDigest.getInstance("SHA-256")
            val versionInputs = listOf(dynmapVersion, buildNumber, airMapVersion)
            webAssets.update(versionInputs.joinToString("\u0000").toByteArray())
            webInputs.files.sortedBy { it.relativeTo(webRoot.asFile).invariantSeparatorsPath }.forEach { file ->
                val relativePath = file.relativeTo(webRoot.asFile).invariantSeparatorsPath
                webAssets.update("\u0000$relativePath\u0000".toByteArray())
                webAssets.update(MessageDigest.getInstance("SHA-256").digest(file.readBytes()))
            }
            val shortHash = webAssets.digest().take(4).joinToString("") { "%02x".format(it) }
            "$webVersion-$shortHash"
        } else {
            webVersion
        }
        inputs.files(webInputs)

        val resourceProperties = mapOf(
            "buildnumber" to buildNumber,
            "airmapversion" to airMapVersion,
            "minecraftversion" to libs.versions.minecraft.get(),
            "minecraftcompatible" to libs.versions.minecraftRuntime.get(),
            "mariadbdriverversion" to libs.versions.mariadbJavaClient.get(),
            "webassets" to webAssetId,
            "revision" to rootProject.ext.get("revision").toString(),
            "version" to dynmapVersion
        )
        inputs.properties(resourceProperties)

        from(jdbcDrivers) {
            into("extracted/drivers")
        }

        // replace stuff in mcmod.info, nothing else
        filesMatching(
            listOf(
            "core.yml",
            "airmap-minecraft-version.properties",
            "lightings.yaml",
            "perspectives.yaml",
            "shaders.yaml",
            "extracted/web/js/version.js",
            "extracted/web/index.html"
                )) {
            // replace version and mcversion
            expand(resourceProperties)
        }

        eachFile {
            val prefix = "extracted/web/js/"
            if (path.startsWith(prefix)) {
                path = prefix + "system-$webAssetId/" + path.removePrefix(prefix)
            }
        }
        includeEmptyDirs = false
    }

    jar {
       archiveClassifier = "unshaded"
    }

    shadowJar {
        dependencies {
            include(dependency(libs.snakeYaml))
            include(dependency(libs.owaspHtmlSanitizer))
            include(dependency(":DynmapCoreAPI"))
        }
        exclude("META-INF/maven/**")
        exclude("META-INF/services/**")

        relocate("org.yaml.snakeyaml", "org.dynmap.snakeyaml")
        relocate("org.owasp.html", "org.dynmap.org.owasp.html")
        relocate("org.owasp.shim", "org.dynmap.org.owasp.shim")

        destinationDirectory = file("../target")
        archiveClassifier = ""
    }

    assemble {
        dependsOn(shadowJar)
    }
}
