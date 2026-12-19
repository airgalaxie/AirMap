plugins {
    `kotlin-dsl`
}

kotlin {
    jvmToolchain(libs.versions.javaTarget.get().toInt())
}

repositories {
    mavenCentral()
    maven { url = uri("https://jitpack.io") }
}

// https://github.com/gradle/gradle/issues/15383
dependencies {
    implementation(files(libs.javaClass.superclass.protectionDomain.codeSource.location))
}