# Villager News port

A Fabric port of the Bedrock add-on *Villager News* for Minecraft Java 26.3, 26.4 and 26.4.1.

The mod contains code only. It does not ship any of the add-on's models, textures, sounds or text.
Instead, it imports them at runtime from your own copy of the add-on.

## Requirements

- Fabric Loader and Fabric API for your Minecraft version
- [GeckoLib](https://modrinth.com/mod/geckolib): 5.5.7 for 26.3; 5.6 for 26.4 and 26.4.1

## Setup

1. Put the jar for your Minecraft version in `mods/`.
2. Put your own `VillagerNews.mcaddon` in `<game directory>/villagernews/`.
3. Start the game. The add-on is converted on first launch into `villagernews/generated/`.

Dedicated servers need the add-on too, in the same place.

## Building

```
./gradlew :26.3:build :26.4:build :26.4.1:build
```

The jars are written to `versions/<version>/build/libs/`.

### Personal build with the add-on inside

If you don't want to copy the add-on by hand, you can build a jar for yourself that carries it:

```
./gradlew :26.4.1:bundledJar -PbundleAddon=/path/to/VillagerNews.mcaddon
```

On first launch the mod copies the bundled add-on into `villagernews/`.
These jars contain the add-on's assets, so don't share them.
