package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SideImportScannerTest {
    private static final String OWN_PACKAGE = "io.github.brainage04.fixture";

    private final SideImportScanner scanner = new SideImportScanner(OWN_PACKAGE);

    private SideImportScanner.Result scan(String source) {
        return scanner.scan(source.lines().toList());
    }

    private List<Integer> hitLines(String source) {
        return scan(source).findings().stream().map(SideImportScanner.Finding::line).toList();
    }

    @Test
    void reportsEveryClientOnlyPackageInASharedClass() {
        assertEquals(List.of(2, 3, 4, 5, 6, 7), hitLines("""
                package io.github.brainage04.fixture.platform;
                import net.minecraft.client.Minecraft;
                import com.mojang.blaze3d.vertex.PoseStack;
                import net.fabricmc.fabric.api.client.rendering.v1.HudLayerRegistrationCallback;
                import net.neoforged.neoforge.client.event.EntityRenderersEvent;
                import io.github.brainage04.fixture.client.ServerSupport;
                import static net.minecraft.client.Minecraft.getInstance;
                """));
    }

    @Test
    void reportsAFullyQualifiedReferenceAndAWildcardImport() {
        assertEquals(List.of(2, 3), hitLines("""
                package fixture;
                import net.minecraft.client.gui.screens.*;
                class Shared { Object o = net.minecraft.client.Minecraft.getInstance(); }
                """));
    }

    @Test
    void aNameSplitByWhitespaceALineBreakOrACommentIsStillOneName() {
        SideImportScanner.Result result = scan("""
                package fixture;
                import net.minecraft.
                    client.Minecraft;
                import net.minecraft./* client implementation */client.gui.Screen;
                import io.github.brainage04.fixture
                    .entity
                    .client.Renderer;
                class Shared {}
                """);

        assertEquals(List.of(2, 4, 5), result.findings().stream().map(SideImportScanner.Finding::line).toList());
        assertEquals("net.minecraft.client.", result.findings().get(0).reference());
        assertEquals("io.github.brainage04.fixture.entity.client.", result.findings().get(2).reference());
    }

    @Test
    void namesTheLineAndTheReference() {
        SideImportScanner.Finding finding = scan("""
                package fixture;
                import io.github.brainage04.fixture.entity.client.Renderer;
                """).findings().get(0);

        assertEquals(2, finding.line());
        assertEquals("import io.github.brainage04.fixture.entity.client.Renderer;", finding.source());
        assertEquals("io.github.brainage04.fixture.entity.client.", finding.reference());
    }

    @Test
    void passesCommonServerAndSharedImports() {
        assertEquals(List.of(), hitLines("""
                package io.github.brainage04.fixture.platform;
                import net.minecraft.world.level.Level;
                import net.minecraft.server.level.ServerPlayer;
                import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
                import net.fabricmc.api.ModInitializer;
                import com.mojang.math.Axis;
                import io.github.brainage04.fixture.server.Handler;
                import io.github.brainage04.fixture.clientele.Thing;
                import io.github.brainage04.other.client.Foreign;
                import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
                import org.apache.http.client.HttpClient;
                """));
    }

    @Test
    void aFileInAClientPackageIsClientCode() {
        SideImportScanner.Result result = scan("""
                package io.github.brainage04.fixture.client;
                import net.minecraft.client.Minecraft;
                """);

        assertEquals("io.github.brainage04.fixture.client", result.packageName());
        assertEquals(List.of(), result.findings());
        assertEquals(List.of(), hitLines("""
                package io.github.brainage04.fixture.mixin.client.gui;
                import net.minecraft.client.Minecraft;
                """));
    }

    @Test
    void aClientPackageDeclarationSplitByWhitespaceOrACommentIsStillClientCode() {
        SideImportScanner.Result result = scan("""
                package io.github.brainage04.fixture . client.gui;
                import net.minecraft.client.Minecraft;
                """);

        assertEquals("io.github.brainage04.fixture.client.gui", result.packageName());
        assertEquals(List.of(), result.findings());
        assertEquals(List.of(), hitLines("""
                package io.github.brainage04.fixture./* client */client;
                import net.minecraft.client.Minecraft;
                """));
    }

    @Test
    void aDefaultPackageFileAfterALongCommentIsScanned() {
        String comment = "// padding\n".repeat(5000);

        assertEquals(List.of(5001), hitLines(comment + "import net.minecraft.client.Minecraft;\nclass Shared {}\n"));
    }

    @Test
    void aPackageThatOnlyContainsTheWordClientIsNotClientCode() {
        assertEquals(List.of(2), hitLines("""
                package io.github.brainage04.fixture.clients;
                import net.minecraft.client.Minecraft;
                """));
    }

    @Test
    void commentsAndStringsAreNotReferences() {
        assertEquals(List.of(), hitLines("""
                package fixture;
                // import net.minecraft.client.Minecraft;
                /* import com.mojang.blaze3d.vertex.PoseStack; */
                /**
                 * See {@link net.minecraft.client.Minecraft}.
                 */
                class Shared {
                    static final String TARGET = "net.minecraft.client.Minecraft";
                    static final String BLOCK = \"""
                            net.minecraft.client.Minecraft
                            \""";
                }
                """));
    }

    @Test
    void theDefaultPackageIsReported() {
        SideImportScanner.Result result = scan("""
                import net.minecraft.client.Minecraft;
                class Shared {}
                """);

        assertEquals("", result.packageName());
        assertEquals(1, result.findings().size());
        assertTrue(result.findings().get(0).source().startsWith("import net.minecraft.client"));
    }
}
