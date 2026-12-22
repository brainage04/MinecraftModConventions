package io.github.brainage04.fixture;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** A mod's screen made of the widgets and the drawing that one case needs. */
final class FixtureScreen extends Screen {
    private final Consumer<FixtureScreen> layout;
    private final BiConsumer<FixtureScreen, GuiGraphicsExtractor> drawing;
    private boolean blurs = true;

    FixtureScreen(Consumer<FixtureScreen> layout, BiConsumer<FixtureScreen, GuiGraphicsExtractor> drawing) {
        super(Component.literal("Fixture"));
        this.layout = layout;
        this.drawing = drawing;
    }

    FixtureScreen(Consumer<FixtureScreen> layout) {
        this(layout, (_, _) -> { });
    }

    FixtureScreen withoutBlur() {
        blurs = false;
        return this;
    }

    @Override
    protected void extractBlurredBackground(GuiGraphicsExtractor graphics) {
        if (blurs) {
            super.extractBlurredBackground(graphics);
        }
    }

    @Override
    protected void init() {
        layout.accept(this);
    }

    void button(String label, int x, int y, int width) {
        addRenderableWidget(Button.builder(Component.literal(label), _ -> { }).bounds(x, y, width, Button.DEFAULT_HEIGHT).build());
    }

    void add(AbstractWidget widget) {
        addRenderableWidget(widget);
    }

    void text(GuiGraphicsExtractor graphics, String text, int x, int y) {
        graphics.text(font, text, x, y, 0xFFFFFFFF);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        drawing.accept(this, graphics);
    }
}
