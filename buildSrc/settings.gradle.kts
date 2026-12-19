plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

//https://github.com/gradle/gradle/issues/15383
dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}