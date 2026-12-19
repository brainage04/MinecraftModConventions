package io.github.brainage04.minecraftmodconventions.gradle.modpublishing;

import org.gradle.api.GradleException;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

public final class ModIcon {
    public static final int SIZE = 512;
    public static final long MAX_BYTES = 512L * 1024L;
    public static final String RELATIVE_PATH = "docs/icon/icon.png";
    public static final String CONTENT_TYPE = "image/png";
    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'
    };

    private ModIcon() {
    }

    public static Path requireValid(Path icon) {
        if (!Files.isRegularFile(icon)) {
            throw new GradleException(
                    "Missing mod icon: " + icon + " (expected " + RELATIVE_PATH + " at the repository root)"
            );
        }
        long bytes;
        try {
            bytes = Files.size(icon);
        } catch (IOException exception) {
            throw new GradleException("Could not read mod icon: " + icon, exception);
        }
        if (bytes > MAX_BYTES) {
            throw new GradleException(
                    "Mod icon " + icon + " is " + bytes + " bytes; the maximum is " + MAX_BYTES + " bytes"
            );
        }
        if (!hasPngSignature(icon)) {
            throw new GradleException("Mod icon " + icon + " is not a valid PNG");
        }
        BufferedImage image;
        try {
            image = ImageIO.read(icon.toFile());
        } catch (IOException exception) {
            throw new GradleException("Mod icon " + icon + " is not a valid PNG", exception);
        }
        if (image == null) {
            throw new GradleException("Mod icon " + icon + " is not a valid PNG");
        }
        if (image.getWidth() != SIZE || image.getHeight() != SIZE) {
            throw new GradleException(
                    "Mod icon " + icon + " is " + image.getWidth() + "x" + image.getHeight()
                            + ", must be " + SIZE + "x" + SIZE
            );
        }
        return icon;
    }

    private static boolean hasPngSignature(Path icon) {
        byte[] signature = new byte[PNG_SIGNATURE.length];
        try (InputStream input = Files.newInputStream(icon)) {
            return input.read(signature) == signature.length && Arrays.equals(signature, PNG_SIGNATURE);
        } catch (IOException exception) {
            throw new GradleException("Could not read mod icon: " + icon, exception);
        }
    }
}
