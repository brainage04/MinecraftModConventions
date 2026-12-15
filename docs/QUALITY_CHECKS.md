# Quality checks

## Vanilla dimension identity check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkVanillaIdentity` under `check`. It warns about the Java sources of the `main` and `client` source sets that compare with a vanilla dimension, writes each `file:line` to `build/reports/vanilla-identity.txt`, and names them in the build output:

- `Level.OVERWORLD`, `Level.NETHER` or `Level.END` (also through `ServerLevel`/`ClientLevel` or a static import) or a `BuiltinDimensionTypes` key, compared with `==`, `!=`, `equals(…)` or `is(…)`
- such a key on the same line as `dimension()`, `dimensionType()` or `dimensionTypeRegistration()`, as in `matches(Level.NETHER, level.dimension())`.

Other uses of the keys, such as `server.getLevel(Level.END)`, and comparisons with a mod's own dimensions pass. GameTest and other source sets are not checked. The patterns are in `gradle-plugin/java-quality-conventions/src/main/resources/…/vanilla-identity-patterns.txt`.

A comparison is right when the feature is about that dimension by name. It is wrong when it stands in for a property
the game reads from data. A datapack dimension, or another mod's dimension, that behaves like this one needs the same
treatment in that case.

- **A property:** sleeping, water evaporating, fog, terrain. Read the data the game itself reads: environment attributes (`level.environmentAttributes().getValue(EnvironmentAttributes.BED_RULE, pos)`, `RESPAWN_ANCHOR_WORKS`, `WATER_EVAPORATES`, …), `level.dimensionType()` properties, tags and game rules. A bed asks the rule its own block gives (`AbstractBedBlock#getBedRule(level, pos)`), so a straw bed reads `STRAW_BED_RULE`. On the client, confirm the attribute is synced (`EnvironmentAttribute.isSyncable()`) or decide it server-side: `BED_RULE` and `STRAW_BED_RULE` are not synced (`EnvironmentAttributes.java:124-129`) and read their defaults on the client.
- **A place:** a Nether kill score, a dungeon theme per vanilla dimension, a command that lists the players in the Nether. The identity check is right.

Two examples from the fleet:

```java
// Place: A dungeon mod writes one theme per vanilla dimension, and the datagen for the Nether theme
// places its structures with the Nether's tags.
if (theme.dimension.equals(Level.NETHER)) { ... }

// Property, and wrong: baritone refuses a water-bucket fall in the Nether. Vanilla asks
// level.environmentAttributes().getValue(EnvironmentAttributes.WATER_EVAPORATES, pos)
// (BucketItem.java:122 in 26.3, :123 in 26.2, :124 in 1.21.11).
if (dimension() == Level.NETHER) return;
```

A mod that really targets one vanilla dimension, or a client mod with no synced rule to read, silences the line or the line above it:

```java
// vanilla-identity: the mod floods only the vanilla End
if (level.dimension() != Level.END) return;
```

The marker is optional. A marker without a reason does not silence anything and still warns. The warning prints only when the task runs: a second build with unchanged sources finds the task up to date, prints no warning and keeps the report from the last run.

## Vanilla tag identity check

`checkVanillaTagIdentities` runs over the same source sets as the dimension check and warns about a comparison or membership test of one vanilla block, item or biome that a vanilla tag also lists. It writes the hits and the tag to use to `build/reports/vanilla-tag-identities.txt`:

```java
if (block == Blocks.RED_BED) { ... }          // block tag #minecraft:beds
if (stack.is(Items.DIAMOND_SWORD)) { ... }    // item tag #minecraft:swords
Set.of(Blocks.RED_BED, Blocks.BLACK_BED)      // block tag #minecraft:beds
```

The identities come from the named Minecraft jars Loom builds for the project (`LoomGradleExtensionAPI#getNamedMinecraftJars` in the conventions plugins): the check reads their `data/minecraft/tags`, so the map always matches the version the mod compiles against instead of a list copied from one release. A tag only makes a hit when its name ends the identity id, ignoring a plural `s` and a leading `is_`: `beds` ends `red_bed`, `oak_logs` ends `oak_log`, `is_forest` ends `forest`. A list such as `beacon_base_blocks` or `bookshelf_books` mentions the identity for one use without naming it, and the check leaves the comparison alone. Tags that only classify a block for a tool, an enchantment, a spawn rule or a structure placement (`mineable/*`, `needs_*_tool`, `enchantable/*`, `has_structure/*`, …) are left out too, because replacing `block == Blocks.ICE` with the pickaxe tag would be wrong. Placing or giving a specific block is a place, not a comparison, and a list built from items (`List.of(new ItemStack(Items.ARROW))`) gives or displays them, so neither is reported. Type checks such as `instanceof BedBlock` are not covered: the tag data names block ids, and one class backs many ids.

The report names the tag id (`block tag #minecraft:beds`) rather than a Java constant, because 26.x moved many tags into `BlockItemTags` and a constant minted from the path would not compile there.

A comparison is right when the feature is about that particular block or item by name, and wrong when it stands in for
a property of the tag (`#minecraft:beds`, `#minecraft:swords`, `#minecraft:is_forest`, …) that a datapack can extend.
`// vanilla-tag: <reason>` silences the line or the line above it, and a marker without a reason still warns.

## Hardcoded world height check

`checkWorldHeight` warns about the literal build limits of the vanilla overworld: `-64`, `319` and `320` next to a `y` or a height name, and `0` or `256` next to a name that says what it holds. It writes the hits to `build/reports/world-height.txt`. It only reports a limit that is compared with, assigned to or passed as a height: `if (y < -64)`, `int maxY = 320;`, `new BlockPos(x, 320, z)`, `Math.min(320, y)`, and not `new BlockPos(x, 0, z)` or `int width = 256`.

A world's build limits come from its dimension type, so a datapack dimension can be 256 blocks tall or start at 0. `level.getMinY()`, `level.getMaxY()` and `level.getHeight()` answer for the level the code runs in, and `level.dimensionType().minY()` and `height()` when no level is at hand. `// world-height: <reason>` silences the line or the line above it, and a marker without a reason still warns.

## Deprecated GameTest API check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkDeprecatedGameTestApis` under `check` over every Java source set. It **fails** the build on `GameTestHelper#makeMockServerPlayerInLevel()`, which is `@Deprecated(forRemoval = true)` in 26.3 (`net/minecraft/gametest/framework/GameTestHelper.java:395` in the 26.3 sources) and deleted in a later release. A comment or a string literal about the method is not a call and does not fail the build. The check is part of the strict policy, so `-PstrictQuality=false` skips it along with Spotless, Checkstyle and the lints. `-PstrictUnchecked=false` does not.

A `@SuppressWarnings("removal")` or `@SuppressWarnings("deprecation")`, on a method, a class or a local declaration, hides a deprecated call from javac, so `-Werror` alone cannot fail on it. The check also reports every such annotation in the scanned sources. A suppression that is understood and still needed keeps a reason on the annotation's line or the line above it, `// deprecated-api: <reason>`. A marker without a reason still fails.

`GameTestHelper#makeMockServerPlayer(GameType)` (`GameTestHelper.java:372`) builds the same server player without joining it to the level, so it is not in the player list: chat, permissions and player-list lookups do not see it. A test that needs a joined player joins one through a supported API. BrainageLib's `testSupport` source set has `GameTestPlayer`, which joins a real player and keeps the clientbound packets.

## Client-only import check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkSideImports` under `check` over the `main` source set. It **fails** the build on an import of, or a fully qualified reference to, client-only code in a class that a dedicated server loads:

- `net.minecraft.client.*` and `com.mojang.blaze3d.*`, which the 26.3 server sources do not contain (`net/minecraft/client` and `com/mojang/blaze3d` exist only in the client tree),
- `net.fabricmc.fabric.api.client.*`, Fabric API's client modules, and `net.neoforged.neoforge.client.*`, NeoForge's client API,
- the mod's own classes under a `client` package: a package below `maven_group` with a `client` segment, such as `io.github.brainage04.magic_carpet.client`.

A name split by whitespace, a line break or a block comment counts as one name. A file is client code, and is never reported, when its `package` has a `client` segment (`...client`, `...mixin.client.gui`), or when it is a mixin that the mixin configs register only for a client: a class in a config's `"client"` array and in no `"mixins"` or `"server"` array of any config (Sponge Mixin applies `"mixins"` on both sides and `"client"` on a client only, `MixinConfig.java:858-866` in 0.8.7). Every `*mixin*.json` in any project's `src/main/resources` or `src/client/resources` counts, so a mixin in `common` that `fabric`'s and `neoforge`'s configs both list under `"client"` is client code, and one that either config lists under `"mixins"` is not. `src/client` of a split Fabric project, GameTest and recording sources are not scanned.

A NeoForge `@Mod(dist = Dist.CLIENT)` class lives in `neoforge/src/main`, which is not split, so it belongs in a `client` package (`<base>.neoforge.client`) to count as client code.

The message names each `file:line` and says to move the class into client code (a `client` package, or the `"client"` array of its mixin config) and a call into a client entrypoint (a `ClientModInitializer` on Fabric, a `@Mod(dist = Dist.CLIENT)` class on NeoForge), so shared and server initialization never reaches it. A comment or a string literal that names client code is not a reference.

The check belongs to the strict policy: `-PstrictQuality=false` skips it, `-PstrictUnchecked=false` does not. Every mod that applies either plugin gets it by default, whatever its `mod_side`, except `mod_side=client` mods, where the whole mod is client code and the task is skipped. `mod_side=server` mods get it too, so a client mixin in `common` fails there until it moves to a `client` package or a client config.

## Film setting check

`fabric-mod-conventions` and `multiloader-mod-conventions` (in `common`, `fabric` and `neoforge`) register `checkFilmSettings` under `check`. It **fails** the build on a write to a locked film setting in the `recording`, `gallery` and `gametest` source sets: every file under `src/recording` or `src/gallery`, and any file that names `ClientGameTestContext` or `FabricClientGameTest`, so server GameTests are not scanned. A write after the run has started changes the picture between two scenarios of one video, and a write before the first scenario repeats a value the shared film options (the `SHOWCASE` profile) already hold.

The locked settings are the film profile ids (`fov`, `fovEffectScale`, `bobView`, `damageTiltStrength`, `screenEffectScale`, `darknessEffectScale`, `notificationDisplayTime`, `autoSuggestions`, `gamma`, `guiScale`, `renderDistance`, `simulationDistance`, `particles`, `chunkSectionFadeInTime`, `entityDistanceScaling`, `cloudStatus`, `biomeBlendRadius`, `ambientOcclusion`, `entityShadows`, `weatherRadius`, `attackIndicator`, `cameraType`, `hideGui`, `smartCull`) and the settings the profile does not hold: `mipmapLevels`, the chat options, time of day, weather, fog, shaders and resource packs. `film-setting-patterns.txt` lists the exact calls. A statement split over lines is joined first, so `client.options` / `.entityDistanceScaling()` / `.set(...)` is one hit, reported on the line of `.set(`. A helper that wraps a call hides its call sites, so the helper names used in the mods' recording code (`setTimeOfDay`, `setWorldTime`, `setDayTime`, `moveToTimeMarker`, `prepareDayClear`, `setHudHidden`) are patterns of their own. A helper with another name is reported once, at the command or option call inside it.

A hit is declared with `// film-setting: <reason>` on its line, the line above it or the line above the first line of a split statement, or with `ClientGameTestStages.allowSetting(context, "<id>", "<reason>")` or `allowSettingForTake` anywhere in the same file, where `<id>` and `<reason>` are string literals and the reason is not blank. Only the runtime form is checked at run time (R6), and only for film profile ids. The comment is the declaration for galleries, time, weather, fog, shaders and resource packs. A marker without a reason still fails. Delete a write instead when the shared film options already set the value.

The check belongs to the strict policy: `-PstrictQuality=false` skips it.

## Style checks and fixStyle

`java-quality-conventions` adds these Checkstyle modules to the strict policy. Each fails the build for every finding, as do `MethodName` and the older modules (`AvoidStarImport`, `UnusedImports` and the others).

| Module | What it checks | Findings in the fleet | Mods |
| --- | --- | --- | --- |
| `FinalParameters` | `final` on constructor and method parameters with a body. Interface methods (default and static ones too), abstract methods and record components are exempt. | 9152 | 26 |
| `FinalLocalVariable` | `final` on a local that is never reassigned. An enhanced-for variable is exempt, because `fixStyle` cannot add it. | 8775 | 26 |
| `RequireThis` | `this.` on instance fields and instance method calls, in every class. Static members never take `this.`. | 6243 | 25 |
| `NeedBraces` | braces on `if`, `else`, `for`, `while` and `do`. | 1491 | 17 |
| `IllegalImport` | no nullability annotation from `org.jspecify`, `org.checkerframework`, `androidx.annotation`, `edu.umd.cs.findbugs.annotations`, `org.eclipse.jdt.annotation`, and no `javax.annotation` or `jakarta.annotation` `Nullable`, `Nonnull` or `CheckForNull`. `org.jetbrains.annotations` is the one to use. | 31 | 7 |
| `TypeName` for enums | an enum with constants is named `Enum...`. An empty enum of static utilities keeps its utility name. | 71 | 19 |
| `TypeName` for interfaces | an interface is named `I...`, `...Extension` or `...Mixin`. | 71 | 18 |
| `ConstantName` | a `public static final` field is `UPPER_SNAKE_CASE`, or `modid$UPPER_SNAKE_CASE` in a mixin. A private, protected or package-private one is exempt, so a private static service object such as `logger` stays lower camel case. | 9 | 3 |
| `MemberName` | an instance field is lower camel case, or `modid$name` for a mixin member. | 1 | 1 |
| `StaticVariableName` | a non-final static field is lower camel case, or `modid$name` for a mixin member. | 17 | 4 |
| `MethodName` | a method is lower camel case, `modid$name` or `target$purpose`. `__init__$tail` is allowed. | 0 | 0 |
| `MagicNumber` | a number other than -1, 0, 1 and 2 in the `main` and `client` sources is named by a constant. A field constant, an annotation argument and the numbers of `hashCode` are exempt. | 1443 | 21 |
| `IllegalToken` | no `assert` in the `main` and `client` sources, because the JVM skips it unless it runs with `-ea`. Check the input and throw. | 0 | 0 |

The counts are findings in the `src` trees of the 26 checkouts that apply a conventions plugin, at their `HEAD` on 1 Dec 2026, all source sets. Three things are not checked: an enum constant's case, `final` on a field, and the difference between a utility interface and any other interface, so the interface check flags every interface that is not named `I...`, `...Extension` or `...Mixin`.

`./gradlew fixStyle` runs six OpenRewrite recipes from `org.openrewrite.recipe:rewrite-static-analysis` and `rewrite-java` on every source set, then `fixStyleResidual`, then `spotlessApply`: `ExplicitThis` adds `this.` to instance field and method references, `FinalizeLocalVariables` and `FinalizeMethodArguments` add `final` to a local and a parameter that are never reassigned, `FinalizePrivateFields` adds `final` to a private field that is never reassigned, and `NeedBraces` adds the braces. `RemoveUnusedImports` replaces a star import with the imports of the names the file uses, and drops unused imports. `fixStyleResidual` then runs Checkstyle on the rewritten sources and inserts the `final` and `this.` it still reports, such as the `final` of a local that is assigned after its declaration and the `this.` of a field that is the receiver of a field access (`peer.total`). Reassigned parameters, identifiers that need renaming and illegal nullability imports require manual correction. A local that the code reassigns needs no `final`. The task compiles the sources first, so the project has to build. The OpenRewrite plugin comes with `java-quality-conventions`, and the recipe module downloads when the task first runs. `rewrite-static-analysis` is under the Moderne Source Available License, the OpenRewrite core under Apache 2.0.

## Code conventions check

`fabric-mod-conventions` and `multiloader-mod-conventions` register `checkCodeConventions` under `check` over the `main` and `client` sources. It reads `mod_id` and writes the hits to `build/reports/code-conventions.txt`. The rules, and the fleet's findings in the `main` and `client` sources of the same 26 checkouts:

| Rule | What it reports | Findings | Mods | Fails |
| --- | --- | --- | --- | --- |
| `MIXIN_MEMBER` | a field or method that a `@Mixin` class adds without `@Unique` or without the `modid$` prefix. `@Shadow`, `@Accessor`, `@Invoker`, `@Overwrite`, `@Override` members, constructors and injection callbacks are exempt. The prefix is the `mod_id` with every character a Java name cannot hold, such as a hyphen, turned into `_`. | 44 | 6 | the build |
| `INJECTOR_NAME` | an injection callback (`@Inject`, `@Redirect`, `@ModifyArg`, `@ModifyArgs`, `@ModifyVariable`, `@ModifyConstant`, `@ModifyExpressionValue`, `@ModifyReceiver`, `@ModifyReturnValue`, `@WrapOperation`, `@WrapWithCondition`, `@WrapMethod`) that is not named `target$purpose`, such as `update$head`, `handleLogin$tail` or `__init__$tail`. `modid$purpose` is reported too. | 83 | 15 | the build |
| `EXTENSION_MEMBER` | a method of a top-level `...Extension` interface without the `modid$` prefix. | 0 | 0 | the build |
| `STRING_ID` | a string with an uppercase letter, a hyphen or a space where an internal id is built: the path of `Identifier` (or `ResourceLocation`) `fromNamespaceAndPath`, `withDefaultNamespace`, `parse`, `tryParse`, `tryBuild`, `withPath`, `withPrefix` and `withSuffix`, the first argument of `id(...)`, `setId(...)` and `withId(...)`, and a constant or field named `*_ID`, `*Id` or `id`. `MOD_ID` and `modId` may keep a hyphen. | 0 | 0 | the build |
| `BOXED_COLLECTION` | `List`, `Set`, `Map`, `Deque` and the other `java.util` collection types with an `Integer`, `Long`, `Double`, `Float`, `Short` or `Byte` type argument: a Fastutil candidate (`Int2ObjectMap`, `Object2IntMap`, `IntList`, `LongSet`). | 34 | 11 | never |

Every rule but `BOXED_COLLECTION` fails the build. `BOXED_COLLECTION` only ever warns, because the check cannot tell a hot loop from start-up code. `// convention: <reason>` on a line, or on the line above it, silences it, and a marker without a reason still reports. The check does not cover the identifiers of a mod's own settings or category frameworks, only the calls and names above. It matches simple names and does not resolve types, so a class of the mod that is called `Identifier` or `List` is read as the library class.

## Java quality switches

Strict quality is on by default: `spotlessCheck`, Checkstyle, the [deprecated GameTest API check](#deprecated-gametest-api-check), the [client-only import check](#client-only-import-check), and `-Werror` on the three javac lints this library enables, so a deprecated API call, an unchecked cast and a raw type each fail the build.

| Property | Default | What it controls |
| --- | --- | --- |
| `strictQuality` | `true` | The whole policy: `spotlessCheck`, Checkstyle, `checkDeprecatedGameTestApis`, `checkSideImports` and `-Xlint:deprecation`, `-Xlint:unchecked` and `-Xlint:rawtypes` as errors. `false` turns all of it off and leaves the three lints as warnings. |
| `strictUnchecked` | `true` while strict quality is on | The unchecked and rawtypes lints as errors. `false` keeps formatting, Checkstyle and the deprecation group, and does not enable the unchecked and rawtypes lints at all, so nothing is reported for them. |

```shell
./gradlew build                              # strict, the default
./gradlew build -PstrictQuality=false        # nothing enforced, three lints as warnings
./gradlew build -PstrictUnchecked=false      # no unchecked/rawtypes errors
./gradlew fixStyle                           # add final, this. and braces, then format
```

javac's `-Werror` promotes every enabled warning and has no per-category severity, so the switches decide which lints are enabled. With `strictQuality` on and `strictUnchecked` off, the unchecked and rawtypes lints are not enabled, so that build does not show them. The all-off build shows all three as warnings.

The defaults are the constants `DEFAULT_STRICT_QUALITY` and `DEFAULT_STRICT_UNCHECKED` in `JavaQualityConventionsPlugin.java`, and `uncheckedDefault(strictQuality)` ties the unchecked group to the master switch, so `-PstrictQuality=false` cannot leave it on. A project that cannot take unchecked or rawtypes errors, such as one whose Minecraft generics have no mechanical fix, passes `-PstrictUnchecked=false`.
