pluginManagement {
    repositories {
        maven("https://maven.fabricmc.net/")
        maven("https://maven.kikugie.dev/releases")
        gradlePluginPortal()
        mavenCentral()
    }
    plugins {
        // 26.x ships unobfuscated, so plain Loom is used without a mapping layer.
        id("net.fabricmc.fabric-loom") version "1.20.2"
    }
}

plugins {
    id("dev.kikugie.stonecutter") version "0.10.1"
}

stonecutter {
    kotlinController = true
    centralScript = "build.gradle.kts"

    create(rootProject) {
        // Each 26.x release gets its own jar: unobfuscated builds are bound to the exact
        // names they were compiled against.
        versions("26.3", "26.4", "26.4.1")
        vcsVersion = "26.4.1"
    }
}

rootProject.name = "villagernews"
