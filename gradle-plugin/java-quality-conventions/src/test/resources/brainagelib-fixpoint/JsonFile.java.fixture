package io.github.brainage04.brainagelib.storage;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonIOException;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import io.github.brainage04.brainagelib.BrainageLib;
import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import org.slf4j.Logger;

/**
 * One JSON document on disk with an explicit load result and an explicit rule for what a failed
 * load means for later saves.
 *
 * <p>With the default {@link EnumFailedLoadPolicy#KEEP_ORIGINAL}, a file that could not be read or
 * decoded (malformed, rejected by the decoder, for example a newer schema, or unreadable) is never
 * overwritten: {@link #save} returns {@link EnumSaveResult#KEPT_ORIGINAL} until a later {@link
 * #load} succeeds or finds the file missing. Callers keep changes in memory for the session and
 * tell the player or console that they were not saved.
 *
 * <p>Saves go through {@link AtomicFiles}. Load and save problems are logged here; callers report
 * them to players. Instances are thread-safe.
 */
public final class JsonFile<T> {
    private final Path path;
    private final Gson gson;
    private final Type type;
    private final IDecoder<T> decoder;
    private final EnumFailedLoadPolicy failedLoadPolicy;
    private final String description;
    private final Logger logger;
    private final boolean trailingNewline;
    private ILoadResult<T> lastLoad;

    private JsonFile(final Builder<T> builder) {
        this.path = builder.path;
        this.gson = builder.gson;
        this.type = builder.type;
        this.decoder = builder.decoder != null ? builder.decoder : this::decodeWithGson;
        this.failedLoadPolicy = builder.failedLoadPolicy;
        this.description =
                builder.description != null
                        ? builder.description
                        : this.path.getFileName().toString();
        this.logger = builder.logger;
        this.trailingNewline = builder.trailingNewline;
    }

    public static <T> Builder<T> builder(final Path path, final Gson gson, final Class<T> type) {
        return new Builder<>(path, gson, type);
    }

    public static <T> Builder<T> builder(
            final Path path, final Gson gson, final TypeToken<T> type) {
        return new Builder<>(path, gson, Objects.requireNonNull(type, "type").getType());
    }

    public Path path() {
        return this.path;
    }

    /**
     * Reads and decodes the file. A file that does not exist is {@link ILoadResult.Missing}; a
     * document that is not JSON, is JSON {@code null}, or is rejected by the decoder is {@link
     * ILoadResult.Invalid}.
     */
    public synchronized ILoadResult<T> load() {
        ILoadResult<T> result;
        if (Files.notExists(this.path)) {
            result = new ILoadResult.Missing<>();
        } else {
            try (Reader reader = Files.newBufferedReader(this.path)) {
                final JsonElement document = JsonParser.parseReader(reader);
                if (document.isJsonNull()) {
                    throw new JsonParseException("The document is empty");
                }
                final T value = this.decoder.decode(document);
                if (value == null) {
                    throw new JsonParseException("The document decoded to nothing");
                }
                result = new ILoadResult.Loaded<>(value);
            } catch (IOException exception) {
                result = new ILoadResult.IoError<>(exception);
            } catch (JsonIOException exception) {
                // Gson wraps read failures, for example a directory where the file should be.
                result =
                        new ILoadResult.IoError<>(
                                exception.getCause() instanceof IOException cause
                                        ? cause
                                        : new IOException(exception.getMessage(), exception));
            } catch (JsonParseException exception) {
                result = new ILoadResult.Invalid<>(exception);
            } catch (IllegalStateException | UnsupportedOperationException exception) {
                // Thrown by Gson's JsonElement accessors when a decoder meets the wrong shape.
                result =
                        new ILoadResult.Invalid<>(
                                new JsonParseException(exception.getMessage(), exception));
            }
        }
        this.lastLoad = result;
        if (result.failed()) {
            this.logger.error(
                    "Failed to load {} from {}; {}",
                    this.description,
                    this.path,
                    this.failedLoadPolicy == EnumFailedLoadPolicy.KEEP_ORIGINAL
                            ? "the file will not be overwritten and changes apply for this session"
                                    + " only"
                            : "it will be replaced by the next save",
                    result.cause());
        }
        return result;
    }

    /** The result of the most recent {@link #load}, or null when the file was never loaded. */
    public synchronized ILoadResult<T> lastLoad() {
        return this.lastLoad;
    }

    /**
     * Whether {@link #save} would write the file, given the most recent load and the failed-load
     * policy.
     */
    private synchronized boolean savesAllowed() {
        return this.failedLoadPolicy == EnumFailedLoadPolicy.ALLOW_OVERWRITE
                || this.lastLoad == null
                || !this.lastLoad.failed();
    }

    /**
     * Writes {@code value} with this file's Gson, unless the failed-load policy keeps the original
     * file.
     */
    public synchronized EnumSaveResult save(final T value) {
        Objects.requireNonNull(value, "value");
        if (!this.savesAllowed()) {
            this.logger.warn(
                    "Not saving {} to {} because it failed to load; the file is kept unchanged",
                    this.description,
                    this.path);
            return EnumSaveResult.KEPT_ORIGINAL;
        }
        try {
            AtomicFiles.writeText(
                    this.path,
                    writer -> {
                        this.gson.toJson(value, this.type, writer);
                        if (this.trailingNewline) {
                            writer.write('\n');
                        }
                    });
            return EnumSaveResult.SAVED;
        } catch (IOException | RuntimeException exception) {
            this.logger.error("Failed to save {} to {}", this.description, this.path, exception);
            return EnumSaveResult.FAILED;
        }
    }

    private T decodeWithGson(final JsonElement document) {
        return this.gson.fromJson(document, this.type);
    }

    /** What a failed load means for later saves. */
    public enum EnumFailedLoadPolicy {
        /**
         * Never overwrite a file that failed to load; saves return {@link
         * EnumSaveResult#KEPT_ORIGINAL}. The default.
         */
        KEEP_ORIGINAL,
        /** Let the next save replace a file that failed to load. */
        ALLOW_OVERWRITE
    }

    public enum EnumSaveResult {
        SAVED,
        /**
         * Not written because the file failed to load and the policy keeps it; the change applies
         * in memory only.
         */
        KEPT_ORIGINAL,
        /** Writing failed; the previous file is unchanged. */
        FAILED;

        public boolean saved() {
            return this == SAVED;
        }
    }

    /**
     * Turns the parsed document into a value; throw {@link JsonParseException} to reject it as
     * invalid.
     */
    @FunctionalInterface
    public interface IDecoder<T> {
        T decode(JsonElement document) throws JsonParseException;
    }

    public sealed interface ILoadResult<T> {
        /** Whether the file exists but could not be read or decoded. */
        default boolean failed() {
            return this instanceof Invalid<T> || this instanceof IoError<T>;
        }

        /** The failure, or null when the load did not fail. */
        default Exception cause() {
            return switch (this) {
                case Invalid<T> invalid -> invalid.exception();
                case IoError<T> ioError -> ioError.exception();
                default -> null;
            };
        }

        record Missing<T>() implements ILoadResult<T> {}

        record Loaded<T>(T value) implements ILoadResult<T> {}

        /**
         * Not JSON, JSON {@code null}, or rejected by the decoder (for example an unsupported
         * schema version).
         */
        record Invalid<T>(JsonParseException exception) implements ILoadResult<T> {}

        record IoError<T>(IOException exception) implements ILoadResult<T> {}
    }

    public static final class Builder<T> {
        private final Path path;
        private final Gson gson;
        private final Type type;
        private IDecoder<T> decoder;
        private EnumFailedLoadPolicy failedLoadPolicy = EnumFailedLoadPolicy.KEEP_ORIGINAL;
        private String description;
        private Logger logger = BrainageLib.LOGGER;
        private boolean trailingNewline;

        private Builder(final Path path, final Gson gson, final Type type) {
            this.path = Objects.requireNonNull(path, "path");
            this.gson = Objects.requireNonNull(gson, "gson");
            this.type = Objects.requireNonNull(type, "type");
        }

        /** Replaces plain Gson decoding, for validation, normalisation or migration. */
        public Builder<T> decoder(final IDecoder<T> decoder) {
            this.decoder = Objects.requireNonNull(decoder, "decoder");
            return this;
        }

        public Builder<T> failedLoadPolicy(final EnumFailedLoadPolicy failedLoadPolicy) {
            this.failedLoadPolicy = Objects.requireNonNull(failedLoadPolicy, "failedLoadPolicy");
            return this;
        }

        /**
         * Names the file in log messages, for example "Telekinesis player settings". Defaults to
         * the file name.
         */
        public Builder<T> description(final String description) {
            this.description = Objects.requireNonNull(description, "description");
            return this;
        }

        public Builder<T> logger(final Logger logger) {
            this.logger = Objects.requireNonNull(logger, "logger");
            return this;
        }

        /** Ends every saved document with a line break. */
        Builder<T> trailingNewline() {
            this.trailingNewline = true;
            return this;
        }

        public JsonFile<T> build() {
            return new JsonFile<>(this);
        }
    }
}
