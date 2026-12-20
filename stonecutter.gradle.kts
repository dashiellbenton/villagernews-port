plugins {
    id("dev.kikugie.stonecutter")
}

stonecutter active "26.4.1"

// Loom keeps per-version caches, so run the version builds one after another.
stonecutter.tasks.order("build")

tasks.register("buildAll") {
    group = "project"
    description = "Builds the mod for every supported Minecraft version."
    dependsOn(stonecutter.tasks.named("build").map { it.values })
}
