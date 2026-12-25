package io.github.brainage04.minecraftmodconventions.gradle.quality;

import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Finding;
import io.github.brainage04.minecraftmodconventions.gradle.quality.CodeConventionsScanner.Rule;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CodeConventionsScannerTest {
    private final CodeConventionsScanner scanner =
            new CodeConventionsScanner("magic-carpet", ConfigKeys.read(List.of()));

    private List<Finding> scan(String source) {
        return scanner.scan(List.of(source.split("\n", -1)));
    }

    private List<Finding> scan(String source, Rule rule) {
        return scan(source).stream().filter(finding -> finding.rule() == rule).toList();
    }

    @Test
    void theCodePrefixTurnsCharactersAJavaNameCannotHoldIntoUnderscores() {
        assertEquals("magic_carpet$", CodeConventionsScanner.codePrefix("magic-carpet"));
        assertEquals("simpletpa$", CodeConventionsScanner.codePrefix("simpletpa"));
        assertEquals("_lives$", CodeConventionsScanner.codePrefix("9lives"));
    }

    // ---- a member a mixin adds ---------------------------------------------------------------------------------

    @Test
    void anAddedMemberThatIsUniqueAndPrefixedHolds() {
        List<Finding> findings = scan("""
                package example;

                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private int magic_carpet$ticks;
                    @Unique private static final String magic_carpet$LABEL = "x";

                    @Shadow public abstract int getTicks();
                    @Shadow @Final private int fixed;
                    @Accessor abstract int getHidden();
                    @Override public String toString() { return "x"; }

                    @Unique
                    private void magic_carpet$helper(int value) {
                        this.magic_carpet$ticks = value;
                    }

                    @Inject(method = "tick", at = @At("HEAD"))
                    private void tick$head(CallbackInfo ci) {
                        this.magic_carpet$helper(1);
                    }

                    static {
                        System.out.println("loaded");
                    }
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void anAddedMemberWithoutUniqueOrThePrefixIsReported() {
        List<Finding> findings = scan("""
                package example;

                @Mixin(Player.class)
                abstract class PlayerMixin {
                    private int ticks;
                    @Unique private int counter;
                    private int magic_carpet$noUnique;
                    @Unique
                    private void helper() { }
                }
                """, Rule.MIXIN_MEMBER);

        assertEquals(List.of(5, 6, 7, 9), findings.stream().map(Finding::line).toList());
        assertTrue(findings.get(0).message().contains("`@Unique` and the `magic_carpet$` prefix"));
        assertTrue(findings.get(1).message().contains("the `magic_carpet$` prefix"));
        assertTrue(findings.get(2).message().contains("`@Unique`"));
        assertFalse(findings.get(2).message().contains("prefix"));
    }

    @Test
    void aMixinsConstructorAndNestedTypesAreNotAddedMembers() {
        List<Finding> findings = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin extends Player {
                    PlayerMixin() { super(null); }

                    private record Pair(int a, int b) { }
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void aClassThatIsNotAMixinMayNameItsMembersAsItLikes() {
        assertEquals(List.of(), scan("""
                final class Plain {
                    private int ticks;
                    void helper() { }
                }
                """));
    }

    // ---- an injection callback ---------------------------------------------------------------------------------

    @Test
    void anInjectionCallbackNamedTargetDollarPurposeHolds() {
        List<Finding> findings = scan("""
                @Mixin(Gui.class)
                abstract class GuiMixin {
                    @Inject(method = "update", at = @At("HEAD"))
                    private void update$head(CallbackInfo ci) { }

                    @Inject(method = "<init>", at = @At("TAIL"))
                    private void __init__$tail(CallbackInfo ci) { }

                    @WrapOperation(method = "keyPress", at = @At("INVOKE"))
                    private boolean keyPress$wrapped(Operation<Boolean> original) { return original.call(); }
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void anInjectionCallbackWithoutATargetOrWithTheModPrefixIsReported() {
        List<Finding> findings = scan("""
                @Mixin(Gui.class)
                abstract class GuiMixin {
                    @Inject(method = "update", at = @At("HEAD"))
                    private void onUpdate(CallbackInfo ci) { }

                    @Redirect(method = "update", at = @At("INVOKE"))
                    private int magic_carpet$replaceCall() { return 0; }

                    @ModifyArg(method = "update", at = @At("INVOKE"), index = 0)
                    private int update$head$extra(int value) { return value; }
                }
                """, Rule.INJECTOR_NAME);

        assertEquals(List.of(4, 7, 10), findings.stream().map(Finding::line).toList());
        assertTrue(findings.get(0).message().contains("`onUpdate`"));
        assertTrue(findings.get(0).message().contains("target$purpose"));
    }

    // ---- a method of an extension interface ----------------------------------------------------------------------

    @Test
    void anExtensionInterfaceMethodWithThePrefixHolds() {
        List<Finding> findings = scan("""
                public interface PlayerExtension {
                    int magic_carpet$ticks();
                    default void magic_carpet$reset() { }
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void anExtensionInterfaceMethodWithoutThePrefixIsReportedButAUtilityInterfaceIsNot() {
        List<Finding> extension = scan("""
                public interface PlayerExtension {
                    int ticks();
                }
                """);
        List<Finding> utility = scan("""
                public interface IColor {
                    int alpha(int color);
                }
                """);

        assertEquals(1, extension.size());
        assertEquals(Rule.EXTENSION_MEMBER, extension.get(0).rule());
        assertEquals(2, extension.get(0).line());
        assertEquals(List.of(), utility);
    }

    // ---- an internal string id ------------------------------------------------------------------------------------

    @Test
    void lowercaseUnderscoreIdsHold() {
        List<Finding> findings = scan("""
                final class Ids {
                    static final String MOD_ID = "magic-carpet";
                    static final String PACK_ID = "magic_carpet:legacy_audio";
                    Identifier id() { return Identifier.fromNamespaceAndPath(MOD_ID, "advance_time"); }
                    Identifier parsed() { return Identifier.parse("minecraft:oak_log"); }
                    Identifier fallback() { return Identifier.withDefaultNamespace("textures/gui/%s.png"); }
                    String label = "Hello World";
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void anIdWithUppercaseOrAHyphenIsReported() {
        List<Finding> findings = scan("""
                final class Ids {
                    static final String PACK_ID = "magic-carpet:legacyAudio";
                    Identifier a() { return Identifier.fromNamespaceAndPath(MOD_ID, "AdvanceTime"); }
                    Identifier b() { return Identifier.parse("minecraft:oak-log"); }
                    Object c() { return builder.id("my setting"); }
                    String modId = "magic-carpet";
                }
                """, Rule.STRING_ID);

        assertEquals(List.of(2, 3, 4, 5), findings.stream().map(Finding::line).toList());
        assertTrue(findings.get(0).message().contains("legacyAudio"));
    }

    // ---- boxed number collections ---------------------------------------------------------------------------------

    @Test
    void primitiveSpecialisedAndNonNumberCollectionsHold() {
        List<Finding> findings = scan("""
                import it.unimi.dsi.fastutil.ints.IntList;
                final class Lists {
                    IntList ints = new IntArrayList();
                    List<String> names = new ArrayList<>();
                    Map<String, Boolean> flags = new HashMap<>();
                    Map<String, List<String>> nested = new HashMap<>();
                    boolean less(int a, int b) { return a < b; }
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void aCollectionOfBoxedNumbersIsAWarningCandidate() {
        List<Finding> findings = scan("""
                final class Lists {
                    List<Integer> a = new ArrayList<>();
                    Map<Long, String> b = new HashMap<>();
                    Map<String, Double> c = new HashMap<>();
                    Map<String, List<Integer>> d = new HashMap<>();
                    Set<Short> e;
                }
                """, Rule.BOXED_COLLECTION);

        assertEquals(List.of(2, 3, 4, 5, 6), findings.stream().map(Finding::line).toList());
        assertTrue(Rule.BOXED_COLLECTION.isHint(), "a Fastutil hint never fails the build");
    }

    // ---- logger name and keybind category ------------------------------------------------------------

    @Test
    void aLoggerNamedWithModNameHoldsAndModIdIsAHint() {
        List<Finding> held = scan("""
                final class Logging {
                    Logger named = LoggerFactory.getLogger(MOD_NAME);
                    Logger fixed = LoggerFactory.getLogger("Example");
                }
                """, Rule.LOGGER_NAME);
        List<Finding> broken = scan("""
                final class Logging {
                    Logger a = LoggerFactory.getLogger(MOD_ID);
                    Logger b = getLogger(modId);
                    Logger c = LoggerFactory.getLogger(ExampleMod.MOD_ID);
                }
                """, Rule.LOGGER_NAME);

        assertEquals(List.of(), held);
        assertEquals(List.of(2, 3, 4), broken.stream().map(Finding::line).toList());
        assertTrue(broken.get(0).message().contains("MOD_NAME"));
        assertTrue(Rule.LOGGER_NAME.isHint());
    }

    @Test
    void aKeybindCategoryNamedKeysHoldsAndAnotherSuffixIsAHint() {
        List<Finding> held = scan("""
                final class Keys {
                    KeyMapping.Category a =
                            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "keys"));
                    KeyMapping.Category b =
                            new KeyMapping.Category(Identifier.fromNamespaceAndPath(MOD_ID, "keys"));
                    KeyMapping.Category c = HudRendererLib.getKeyCategory(MOD_ID);
                }
                """, Rule.KEY_CATEGORY);
        List<Finding> broken = scan("""
                final class Keys {
                    KeyMapping.Category a =
                            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "general"));
                    KeyMapping.Category b =
                            new KeyMapping.Category(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
                }
                """, Rule.KEY_CATEGORY);

        assertEquals(List.of(), held);
        assertEquals(List.of(3, 5), broken.stream().map(Finding::line).toList());
        assertTrue(broken.get(0).message().contains("keys"));
        assertTrue(Rule.KEY_CATEGORY.isHint());
    }

    @Test
    void aParsedIdentifierCategoryIsCheckedToo() {
        List<Finding> held = scan("""
                final class Keys {
                    Object a = KeyMapping.Category.register(Identifier.parse("mod:keys"));
                    Object b = KeyMapping.Category.register(Identifier.tryParse("mod:keys"));
                    Object c = KeyMapping.Category.register(ResourceLocation.withDefaultNamespace("keys"));
                }
                """, Rule.KEY_CATEGORY);
        List<Finding> broken = scan("""
                final class Keys {
                    Object a = KeyMapping.Category.register(Identifier.parse("mod:general"));
                    Object b = KeyMapping.Category.register(ResourceLocation.tryParse("mod:main"));
                }
                """, Rule.KEY_CATEGORY);

        assertEquals(List.of(), held);
        assertEquals(List.of(2, 3), broken.stream().map(Finding::line).toList());
    }

    @Test
    void everyRuleButTheAdvisoryHintsCanFailTheBuild() {
        assertFalse(Rule.STRING_ID.isHint());
        assertFalse(Rule.EXTENSION_MEMBER.isHint());
        assertFalse(Rule.MIXIN_MEMBER.isHint());
        assertFalse(Rule.INJECTOR_NAME.isHint());
        assertTrue(Rule.LOGGER_NAME.isHint());
        assertTrue(Rule.KEY_CATEGORY.isHint());
    }

    // ---- the opt-out marker ---------------------------------------------------------------------------------------

    @Test
    void aMarkerWithAReasonSilencesItsLineAndTheLineAfter() {
        List<Finding> findings = scan("""
                final class Ids {
                    String a = "x"; Identifier b = Identifier.parse("a:B"); // convention: the datapack names it so
                    // convention: external format
                    Identifier c = Identifier.parse("a:C");
                    Identifier d = Identifier.parse("a:D");
                }
                """);

        assertEquals(List.of(5), findings.stream().map(Finding::line).toList());
    }

    @Test
    void aMarkerWithoutAReasonStillReports() {
        List<Finding> findings = scan("""
                final class Ids {
                    // convention:
                    Identifier c = Identifier.parse("a:C");
                }
                """);

        assertEquals(1, findings.size());
        assertTrue(findings.get(0).missingReason());
    }

    @Test
    void stringsAndCommentsDoNotHideOrInventDeclarations() {
        List<Finding> findings = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    // private int ticks;
                    /* private int ticks; */
                    @Unique private String magic_carpet$text = "{ ( private int ticks; ";
                    @Unique private String magic_carpet$block = \"\"\"
                            { private int ticks;
                            \"\"\";
                }
                """);

        assertEquals(List.of(), findings);
    }

    @Test
    void everyDeclaratorOfAFieldDeclarationIsChecked() {
        List<Finding> held = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private int magic_carpet$a, magic_carpet$b = 1;
                    @Unique private java.util.Map<String, Integer> magic_carpet$map = new java.util.HashMap<String, Integer>(), magic_carpet$other;
                    @Unique private int[] magic_carpet$array = {1, 2}, magic_carpet$more = new int[] {3, 4};
                    @Unique private <T, U> void magic_carpet$generic() { }
                    @Unique public <T, U> void magic_carpet$generic2(T first, U second) { }
                }
                """, Rule.MIXIN_MEMBER);
        List<Finding> broken = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private int unprefixed, magic_carpet$valid;
                    @Unique private int magic_carpet$first, second = 0;
                    @Unique private int magic_carpet$third = 3, fourth;
                }
                """, Rule.MIXIN_MEMBER);

        assertEquals(List.of(), held);
        assertEquals(List.of(3, 4, 5), broken.stream().map(Finding::line).toList());
        assertTrue(broken.get(0).message().contains("`unprefixed`"));
        assertTrue(broken.get(1).message().contains("`second`"));
        assertTrue(broken.get(2).message().contains("`fourth`"));
    }

    @Test
    void aHyphenInTheNamespaceOfAnIdHoldsButTheNamespaceIsNotTheOnlyPartChecked() {
        List<Finding> held = scan("""
                final class Ids {
                    static final String PACK_ID = "magic-carpet:legacy_audio";
                    Identifier a() { return Identifier.parse("magic-carpet:advance_time"); }
                    Identifier b() { return Identifier.tryParse("magic-carpet:advance_time"); }
                    Identifier c(Identifier base) { return base.withPath("advance_time").withSuffix("_end"); }
                }
                """, Rule.STRING_ID);
        List<Finding> broken = scan("""
                final class Ids {
                    static final String PACK_ID = "magic-carpet:legacyAudio";
                    Identifier a() { return Identifier.parse("magic-carpet:Advance_time"); }
                    Identifier c(Identifier base) { return base.withPath("AdvanceTime"); }
                    Identifier d(Identifier base) { return Identifier.parse("example:base").withSuffix("-suffix"); }
                }
                """, Rule.STRING_ID);

        assertEquals(List.of(), held);
        assertEquals(List.of(2, 3, 4, 5), broken.stream().map(Finding::line).toList());
    }

    @Test
    void aQualifiedBoxedNumberIsACandidateToo() {
        List<Finding> findings = scan("""
                final class Lists {
                    java.util.List<java.lang.Integer> a;
                    java.util.Map<java.lang.Long, String> b;
                    java.util.List<java.lang.String> held;
                    java.util.List<com.example.Integer> alsoHeld;
                }
                """, Rule.BOXED_COLLECTION);

        assertEquals(List.of(2, 3), findings.stream().map(Finding::line).toList());
    }

    @Test
    void mixinAndExtensionTypesNestedInAPlainClassAreChecked() {
        List<Finding> findings = scan("""
                final class Outer {
                    @Mixin(Player.class)
                    abstract static class PlayerMixin {
                        @Unique private int ticks;
                    }

                    interface ShapeExtension {
                        int sides();
                    }
                }
                """);

        assertEquals(List.of(4, 8), findings.stream().map(Finding::line).toList());
    }

    @Test
    void comparisonsAndExplicitTypeArgumentsDoNotMoveDeclaratorBoundaries() {
        List<Finding> held = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private boolean magic_carpet$small = Integer.SIZE < 64, magic_carpet$other;
                    @Unique private java.util.Map<String, Integer> magic_carpet$map = Collections.<String, Integer>emptyMap();
                    @Unique private java.util.Map<@Label("key") String, @a.b.Label(value = {"x", "y"}) Integer> magic_carpet$noted;
                }
                """, Rule.MIXIN_MEMBER);
        List<Finding> broken = scan("""
                @Mixin(Player.class)
                abstract class PlayerMixin {
                    @Unique private boolean magic_carpet$small = LIMIT < 10, unprefixed;
                    @Unique private java.util.Map<String, Integer> magic_carpet$map = Collections.<String, Integer>emptyMap(), second;
                    @Unique private java.util.Map<@Label("key") String, Integer> noted;
                }
                """, Rule.MIXIN_MEMBER);

        assertEquals(List.of(), held);
        assertEquals(List.of(3, 4, 5), broken.stream().map(Finding::line).toList());
        assertTrue(broken.get(0).message().contains("`unprefixed`"));
        assertTrue(broken.get(1).message().contains("`second`"));
        assertTrue(broken.get(2).message().contains("`noted`"));
    }

    @Test
    void typesNestedInEnumsRecordsMixinsAndExtensionsAreChecked() {
        List<Finding> findings = scan("""
                enum ColorUtil {
                    ;

                    interface ShapeExtension {
                        int sides();
                    }
                }

                record Pair(int a) {
                    @Mixin(Player.class)
                    abstract static class PlayerMixin {
                        @Unique private int ticks;
                    }
                }

                @Mixin(Player.class)
                abstract class OuterMixin {
                    interface InnerExtension {
                        int sides();
                    }
                }
                """);

        assertEquals(List.of(5, 12, 19), findings.stream().map(Finding::line).toList());
    }
}
