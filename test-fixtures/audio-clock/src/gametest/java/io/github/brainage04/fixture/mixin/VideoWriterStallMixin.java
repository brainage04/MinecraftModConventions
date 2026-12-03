package io.github.brainage04.fixture.mixin;

import io.github.brainage04.minecraftmodconventions.GameCapture;
import io.github.brainage04.minecraftmodconventions.VideoWriterStallProbe;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = GameCapture.class, remap = false)
public abstract class VideoWriterStallMixin {
    @Redirect(method = "write", at = @At(value = "NEW", target = "(Ljava/io/File;)Ljava/io/FileOutputStream;"))
    private FileOutputStream blockOutput(File file) throws FileNotFoundException {
        return VideoWriterStallProbe.ENABLED
                ? new VideoWriterStallProbe(file, (GameCapture) (Object) this) : new FileOutputStream(file);
    }
}
