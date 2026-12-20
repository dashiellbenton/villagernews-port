plugins {
    id("net.fabricmc.fabric-loom")
}

val mc: String = stonecutter.current.version

// Version range written into fabric.mod.json for this build.
val mcDependency: String = when (mc) {
    "26.3" -> ">=26.3 <26.4"
    "26.4" -> "~26.4 <26.4.1"
    else -> ">=26.4.1 <26.5"
}

val fabricApi: String = when (mc) {
    "26.3" -> "0.170.0+26.3"
    "26.4" -> "0.169.4+26.4"
    else -> "0.170.0+26.4.1"
}

// GeckoLib renders the add-on's Bedrock geometry and animations. Pulled from Modrinth by
// version id, since its version numbers are shared between loaders.
val geckolib: String = when (mc) {
    "26.3" -> "kSxHvs99" // 5.5.7 for 26.3
    else -> "NsCYcB6H" // 5.6 for 26.4
}

version = "${property("mod.version")}+mc$mc"
group = property("mod.group").toString()

base {
    archivesName = "${property("mod.id")}-$mc"
}

repositories {
    maven("https://api.modrinth.com/maven") {
        name = "Modrinth"
        content { includeGroup("maven.modrinth") }
    }
}

dependencies {
    minecraft("com.mojang:minecraft:$mc")
    implementation("net.fabricmc:fabric-loader:${property("deps.loader")}")
    implementation("net.fabricmc.fabric-api:fabric-api:$fabricApi")
    implementation("maven.modrinth:geckolib:$geckolib")
}

loom {
    runConfigs.all {
        ideConfigGenerated(false)
        runDir = "../../run"
    }
    // Same name every launch, so ops and player data stick in the dev server.
    runConfigs.named("client") {
        programArgs("--username", "Dev")
    }
}

java {
    withSourcesJar()
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

tasks.processResources {
    val props = mapOf(
        "version" to version.toString(),
        "mcdep" to mcDependency,
    )
    inputs.properties(props)
    filesMatching("fabric.mod.json") { expand(props) }
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
}

// A personal build with your own add-on inside the jar, so it needs no setup:
//   ./gradlew bundledJar -PbundleAddon=/path/to/VillagerNews.mcaddon
// Never publish these jars: they contain the add-on's assets.
providers.gradleProperty("bundleAddon").orNull?.let { addonPath ->
    val bundledJar = tasks.register<Jar>("bundledJar") {
        group = "build"
        description = "Builds a jar with your own add-on bundled in it, for personal use."
        archiveClassifier = "bundled"
        val jar = tasks.named<Jar>("jar")
        dependsOn(jar)
        from(jar.flatMap { it.archiveFile }.map { zipTree(it) })
        from(file(addonPath)) {
            into("villagernews_bundled")
            rename { "VillagerNews.mcaddon" }
        }
        duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    }
    tasks.named("assemble") { dependsOn(bundledJar) }
}
