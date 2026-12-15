# Gallery capture standards

Every mod's screenshot gallery follows these rules so Modrinth, CurseForge and README pictures look like real survival gameplay. Gallery staging classes live in `src/recording/java` alongside film code.

- **Natural worlds and distinct environments.** Capture every scenario in a naturally generated normal world, never a superflat world. Give each separate scenario a distinct biome or clearly different surroundings. Keep the same locked camera and scene across matched before-and-after pairs.
- **Clean frames.** Hide HUD debug overlays, including top-right FPS, coordinate and performance panels, unless the mod itself is a HUD mod. Call `ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.HIDDEN)` to hide the recorder's performance overlay, and `ClientGameTestCommands.clearChat(context)` to clear chat before capture. Disable the spectator locator bar through `server.getGameRules().set(GameRules.LOCATOR_BAR, false, server)` (`GameRules.java:49` in the 26.3 sources, default `true`).
- **Realistic player gear.** Equip at least full iron armour, up to full diamond, or a mix of iron and diamond. Never use gold, chainmail or leather armour. Give players a shield in about half of scenarios, and omit shields in archery or melee scenarios that specify no shields. Arrange every hotbar using the [standard nine-slot hotbar](#standard-nine-slot-hotbar).
- **Varied playthrough state.** Vary armour tiers, item counts, XP levels, XP progress bar fill, health, hunger and occasional golden-apple absorption across scenarios. Each shot should look like a separate playthrough.
- **Real player accounts and skins.** Stage players with real Mojang accounts and signed skins, never default Steve or Alex skins. Set `ClientInformation.modelCustomisation` to the bitwise OR of every `PlayerModelPart.getMask()` (`PlayerModelPart.java:7-15` in the 26.3 sources) so every outer skin layer renders. `ClientInformation.createDefault()` (`ClientInformation.java:47-49`) sets that mask to `0` and hides all outer layers.
- **Visual review before approval.** Inspect every rendered PNG for layout, overlaps, lighting, camera framing, Z-fighting and block seams before presenting a gallery for approval. Open review sets in Dolphin rather than Tern image panes.

## Gallery preset

A gallery that adopts the preset shows the same view. `GalleryPreset` holds the values and `ClientGameTestOptions.galleryOptions(recorderScreen, gpuRendering, captureFrameRate)` returns the matching `options.txt` entries for a Gradle gallery task. A mod calls them in place of its own constants. Nothing applies them to a mod that does not.

| Setting | Value | Why |
| --- | --- | --- |
| Visible distance | 64 chunks | 32 vanilla chunks (`renderDistance`, `view-distance`), then a LOD renderer out to 64. |
| Simulation distance | 8 chunks | Five of the six galleries that existed when the preset was written used 8. |
| GUI scale, FOV | 3, 70 | `ShowcaseStandard`. |
| Chat width | 1.0 | Full width, the game's default. |
| Biome blend, mipmaps, entity distance scaling, clouds | 2, 4, 1.0, on | The gallery options every mod repeated. |
| Graphics backend | OpenGL first | Voxy requires OpenGL and Distant Horizons draws with it on 26.3, so `preferredGraphicsBackend` is `opengl`. The game tries Vulkan when OpenGL fails to start (`Minecraft.java:474-503`). Check the backend in the log. |
| Time of day | sunrise 23200, daytime 6000, sunset 12800 | `GalleryPreset.TimeOfDay`. Sunrise and sunset sit in the peak of the sunrise and sunset glow of the overworld timeline. |

The game refuses more than 32 chunks: `renderDistance` in `options.txt` outside 2 to 32 leaves the default of 12, `OptionInstance.set` resets it to the default, and the server clamps `view-distance` to 32. `GalleryPreset.apply(options)` and `applyServerProperties(properties)` therefore ask for 32. `apply` does not set mipmap levels, because changing the option does not rebuild the texture atlas of a running client. Pass the mipmap level at startup through `ClientGameTestOptions.galleryOptions`. `GalleryFrustum.chunks(...)` lists the chunks of the 64-chunk disc whose footprint touches the camera's view wedge (measured from the exact camera position and widened by a margin), plus a near disc behind it, so only those need generating.

`scripts/gallery_check.py REPO` fails when a mod's gallery code or gallery Gradle task sets one of these to another value, leaves a value it cannot resolve, or sets the server's `view-distance` without `simulation-distance`. `scripts/gallery-exceptions.json` lists a setting with the values it may have and a reason. `--table` prints every setting it finds. Approved exceptions today: BrainageHUD GUI scale 2 and MagicCarpet FOV 60. `GalleryPreset.apply` needs a running client and no unit test calls it.

## Gallery worlds

`scripts/gallery-worlds.json` lists one curated seed (A-5464) per archetype with the gallery mods that use it. IceSkates uses `frozen-icy-cliff-falls`. MagicCarpet, SimpleTPA and BrainageHUD use `clearing-frozen-peak-ring`. VeinMiner uses `cliff-open-lush-arc`. AcceleratedDamage uses `valley-range-around-ocean`. Each entry has the pregeneration centre and radius (64 chunks) and the sunrise, day and sunset camera poses.

`scripts/showcase_pregen.py MODS_DIR SERVER_JAR OUT_DIR WORLD_ID...` generates a listed world on a headless Fabric 26.3 server with Chunky. `MODS_DIR` holds Fabric API, Chunky, and optionally C2ME and Lithium. The world lands in `OUT_DIR/seed<seed>-26.3-r64/world`. A `pregen-done` file marks it finished and makes the next run skip it. The galleries still build their own worlds from `GALLERY_SEED`, and nothing loads these worlds yet.

## Standard nine-slot hotbar

Arrange every player's hotbar left to right from slot 1 to slot 9. Keep arrows in the inventory rather than on the hotbar.

| Slot | Item | Alternative |
| --- | --- | --- |
| `1` | Sword | |
| `2` | Axe | Fishing rod (move the axe to the inventory) |
| `3` | Shovel | Bow (move the shovel to the inventory) |
| `4` | Pickaxe | Ender pearls |
| `5` | Regular food (bread, steak or golden carrots) | |
| `6` | Healing food (golden apples) | |
| `7` | Lava bucket | |
| `8` | Blocks | |
| `9` | Water bucket | |
