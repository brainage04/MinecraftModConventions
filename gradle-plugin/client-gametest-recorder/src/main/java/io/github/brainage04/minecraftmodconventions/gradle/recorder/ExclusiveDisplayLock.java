package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

final class ExclusiveDisplayLock implements AutoCloseable {
    private static final String LOCK_PREFIX = ".gtr-recording-display-";

    private final FileChannel channel;
    private final FileLock lock;

    private ExclusiveDisplayLock(FileChannel channel, FileLock lock) {
        this.channel = channel;
        this.lock = lock;
    }

    static File lockFile(String display) {
        String name = display == null ? "" : display.strip();
        if (name.startsWith(":")) {
            name = name.substring(1);
        }
        name = name.replaceAll("[^A-Za-z0-9._-]", "-");
        if (name.isEmpty()) {
            name = "default";
        }
        return new File(System.getProperty("java.io.tmpdir", "/tmp"), LOCK_PREFIX + name + ".lock");
    }

    static ExclusiveDisplayLock tryAcquire(String display) {
        Path path = lockFile(display).toPath();
        FileChannel channel = null;
        try {
            channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
            FileLock lock = channel.tryLock();
            if (lock == null) {
                channel.close();
                return null;
            }
            return new ExclusiveDisplayLock(channel, lock);
        } catch (OverlappingFileLockException heldByThisJvm) {
            closeQuietly(channel);
            return null;
        } catch (IOException exception) {
            closeQuietly(channel);
            throw new UncheckedIOException("Cannot take the recording display lock " + path, exception);
        }
    }

    @Override
    public void close() {
        try {
            lock.release();
        } catch (IOException exception) {
        }
        closeQuietly(channel);
    }

    private static void closeQuietly(FileChannel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException exception) {
        }
    }
}
