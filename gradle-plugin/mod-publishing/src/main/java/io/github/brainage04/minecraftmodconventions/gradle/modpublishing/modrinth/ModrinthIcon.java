package io.github.brainage04.minecraftmodconventions.gradle.modpublishing.modrinth;

import org.gradle.api.GradleException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

final class ModrinthIcon {
    static final int SIZE = 512;
    static final long MAX_BYTES = 512L * 1024L;

    private ModrinthIcon() {
    }

    static void validate(Path icon, Path docsIcon) throws IOException {
        if (!Files.isRegularFile(icon)) {
            throw new GradleException("Modrinth icon does not exist: " + icon);
        }
        if (!"png".equals(extension(icon))) {
            throw new GradleException("Modrinth icon must be a PNG file: " + icon);
        }
        long bytes = Files.size(icon);
        if (bytes > MAX_BYTES) {
            throw new GradleException(
                    "Modrinth icon is too large: " + bytes + " bytes, max " + MAX_BYTES + " bytes: " + icon
            );
        }
        validatePng(icon);
        if (docsIcon != null) {
            if (!Files.isRegularFile(docsIcon)) {
                throw new GradleException("Modrinth docs icon does not exist: " + docsIcon);
            }
            if (Files.mismatch(icon, docsIcon) != -1L) {
                throw new GradleException(
                        "Modrinth icon " + icon + " differs from " + docsIcon
                                + ": docs/icon/icon.png and the in-jar icon must be byte-identical"
                );
            }
        }
    }

    private static void validatePng(Path icon) throws IOException {
        byte[] header = Files.readAllBytes(icon);
        byte[] signature = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10};
        if (header.length < 33) {
            throw new GradleException("Modrinth icon is not a valid PNG: " + icon);
        }
        for (int index = 0; index < signature.length; index++) {
            if (header[index] != signature[index]) {
                throw new GradleException("Modrinth icon is not a PNG file: " + icon);
            }
        }
        if (header[8] != 0 || header[9] != 0 || header[10] != 0 || header[11] != 13
                || header[12] != 'I' || header[13] != 'H' || header[14] != 'D' || header[15] != 'R') {
            throw new GradleException("Modrinth icon is not a valid PNG: " + icon);
        }
        int width = intValue(header, 16);
        int height = intValue(header, 20);
        int bitDepth = header[24] & 0xFF;
        int colourType = header[25] & 0xFF;
        int interlace = header[28] & 0xFF;
        if (width != SIZE || height != SIZE) {
            throw new GradleException(
                    "Modrinth icon must be " + SIZE + "x" + SIZE + ", got " + width + "x" + height + ": " + icon
            );
        }
        if (bitDepth != 8 || colourType != 6 || interlace != 0) {
            throw new GradleException(
                    "Modrinth icon must be an 8-bit RGBA non-interlaced PNG "
                            + "(bit depth " + bitDepth + ", colour type " + colourType
                            + ", interlace " + interlace + "): " + icon
            );
        }
    }

    private static int intValue(byte[] bytes, int offset) {
        return ((bytes[offset] & 0xFF) << 24)
                | ((bytes[offset + 1] & 0xFF) << 16)
                | ((bytes[offset + 2] & 0xFF) << 8)
                | (bytes[offset + 3] & 0xFF);
    }

    private static String extension(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
