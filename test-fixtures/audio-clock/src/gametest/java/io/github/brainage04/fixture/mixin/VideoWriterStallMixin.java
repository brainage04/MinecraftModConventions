package io.github.brainage04.fixture.mixin;

import io.github.brainage04.minecraftmodconventions.GameCapture;
import io.github.brainage04.minecraftmodconventions.VideoWriterStallProbe;
import java.nio.channels.WritableByteChannel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(value = GameCapture.class, remap = false)
public abstract class VideoWriterStallMixin {
    @ModifyArg(method = "write", index = 2, at = @At(value = "INVOKE",
            target = "Lio/github/brainage04/minecraftmodconventions/GameCapture;writeFrames(Lio/github/brainage04/minecraftmodconventions/GameCapture$FrameRing;Lio/github/brainage04/minecraftmodconventions/GameCapture$FrameRing;Ljava/nio/channels/WritableByteChannel;Ljava/io/OutputStream;JLjava/lang/Runnable;)V"))
    private WritableByteChannel blockOutput(WritableByteChannel video) {
        return VideoWriterStallProbe.ENABLED ? new VideoWriterStallProbe(video, (GameCapture) (Object) this) : video;
    }
}
