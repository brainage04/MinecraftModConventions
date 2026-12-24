package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientCardCheckTest {
    private static final String LINE = "[02:46:00] [Render thread/INFO]: Using graphics device: ";

    @Test
    void onlyACardPasses() {
        assertNull(ClientCardCheck.failure(LINE + "NVIDIA GeForce GTX 1060/PCIe/SSE2 (OpenGL)\n"));
        assertTrue(ClientCardCheck.failure(LINE + "llvmpipe (LLVM 20.1.2, 256 bits)\n").contains("software"));
        assertTrue(ClientCardCheck.failure("the client logged no device\n").contains("no graphics device"));
    }
}
