package game.save;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Fallout 4-style multi-slot save manager writing GZIP-compressed JSON {@link GameSavePayload} files.
 */
public class SaveManager {

    public static final String QUICKSAVE_FILENAME = "quicksave.sav";
    public static final int AUTOSAVE_SLOTS = 3;
    private static final String SAVE_EXTENSION = ".sav";

    private final Path savesDirectory;
    private final ObjectMapper objectMapper;
    private int nextAutosaveSlot;

    public SaveManager() {
        this(Path.of("saves"), createDefaultObjectMapper());
    }

    public SaveManager(Path savesDirectory) {
        this(savesDirectory, createDefaultObjectMapper());
    }

    public SaveManager(Path savesDirectory, ObjectMapper objectMapper) {
        this.savesDirectory = Objects.requireNonNull(savesDirectory, "savesDirectory must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.nextAutosaveSlot = determineInitialAutosaveSlot(savesDirectory);
    }

    public static ObjectMapper createDefaultObjectMapper() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    public Path getSavesDirectory() {
        return savesDirectory;
    }

    /**
     * Writes the save payload to {@code saves/quicksave.sav} using GZIP compression.
     */
    public Path quickSave(GameSavePayload state) {
        Objects.requireNonNull(state, "state must not be null");
        Path target = savesDirectory.resolve(QUICKSAVE_FILENAME);
        writeCompressed(target, state);
        return target;
    }

    /**
     * Rotates autosaves across {@code saves/autosave_1.sav}, {@code autosave_2.sav}, and {@code autosave_3.sav}.
     */
    public synchronized Path autoSave(GameSavePayload state) {
        Objects.requireNonNull(state, "state must not be null");
        int slot = nextAutosaveSlot;
        nextAutosaveSlot = (slot % AUTOSAVE_SLOTS) + 1;
        Path target = savesDirectory.resolve("autosave_" + slot + SAVE_EXTENSION);
        writeCompressed(target, state);
        return target;
    }

    /**
     * Writes a named manual save file ({@code <name>.sav}) inside the saves directory.
     */
    public Path manualSave(String name, GameSavePayload state) {
        Objects.requireNonNull(state, "state must not be null");
        String fileName = sanitizeManualSaveName(name);
        Path target = savesDirectory.resolve(fileName);
        writeCompressed(target, state);
        return target;
    }

    /**
     * Decompresses and deserializes a {@link GameSavePayload} from the given save file.
     */
    public GameSavePayload load(Path saveFile) {
        Objects.requireNonNull(saveFile, "saveFile must not be null");
        if (!Files.exists(saveFile)) {
            throw new IllegalArgumentException("Save file does not exist: " + saveFile);
        }
        try (InputStream fileIn = Files.newInputStream(saveFile);
             GZIPInputStream gzipIn = new GZIPInputStream(fileIn)) {
            return objectMapper.readValue(gzipIn, GameSavePayload.class);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load GZIP save file: " + saveFile, e);
        }
    }

    public GameSavePayload loadQuickSave() {
        return load(savesDirectory.resolve(QUICKSAVE_FILENAME));
    }

    public GameSavePayload loadManualSave(String name) {
        return load(savesDirectory.resolve(sanitizeManualSaveName(name)));
    }

    /**
     * Lists metadata for all valid {@code .sav} files in the saves directory, newest first.
     */
    public List<SaveMetadata> listSaves() {
        if (!Files.exists(savesDirectory)) {
            return List.of();
        }
        List<SaveMetadata> results = new ArrayList<>();
        try (Stream<Path> files = Files.list(savesDirectory)) {
            List<Path> savFiles = files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(SAVE_EXTENSION))
                    .toList();
            for (Path file : savFiles) {
                results.add(load(file).metadata());
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to list saves in: " + savesDirectory, e);
        }
        results.sort(Comparator.comparing(SaveMetadata::timestamp).reversed());
        return List.copyOf(results);
    }

    /**
     * Loads the most recent save across all slots, if any exists.
     */
    public Optional<GameSavePayload> loadLatestSave() {
        if (!Files.exists(savesDirectory)) {
            return Optional.empty();
        }
        try (Stream<Path> files = Files.list(savesDirectory)) {
            return files
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(SAVE_EXTENSION))
                    .map(this::load)
                    .max(Comparator.comparing(payload -> payload.metadata().timestamp()));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to inspect saves in: " + savesDirectory, e);
        }
    }

    /**
     * Atomically writes GZIP-compressed JSON by staging into a temporary file first,
     * preventing half-written save files if a crash occurs mid-write.
     */
    private void writeCompressed(Path target, GameSavePayload state) {
        try {
            Files.createDirectories(savesDirectory);
            Path tempFile = Files.createTempFile(savesDirectory, "save-", ".tmp");
            try {
                try (OutputStream fileOut = Files.newOutputStream(tempFile);
                     GZIPOutputStream gzipOut = new GZIPOutputStream(fileOut)) {
                    objectMapper.writeValue(gzipOut, state);
                }
                Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException moveOrWriteFailure) {
                try {
                    // Fallback when filesystem does not support ATOMIC_MOVE across mounts
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    Files.deleteIfExists(tempFile);
                    throw moveOrWriteFailure;
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write GZIP save file: " + target, e);
        }
    }

    /** Picks the first unused autosave slot, or the slot after the most recently modified file. */
    private static int determineInitialAutosaveSlot(Path savesDirectory) {
        if (!Files.exists(savesDirectory)) {
            return 1;
        }
        int newestSlot = 0;
        FileTime newestTime = null;
        for (int slot = 1; slot <= AUTOSAVE_SLOTS; slot++) {
            Path candidate = savesDirectory.resolve("autosave_" + slot + SAVE_EXTENSION);
            if (!Files.exists(candidate)) {
                return slot;
            }
            try {
                FileTime modified = Files.getLastModifiedTime(candidate);
                if (newestTime == null || modified.compareTo(newestTime) > 0) {
                    newestTime = modified;
                    newestSlot = slot;
                }
            } catch (IOException ignored) {
                return slot;
            }
        }
        return (newestSlot % AUTOSAVE_SLOTS) + 1;
    }

    /** Rejects path traversal attempts and normalizes manual save names into {@code <name>.sav}. */
    private static String sanitizeManualSaveName(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Save name must not be null or blank");
        }
        String trimmed = name.trim();
        if (trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\")) {
            throw new IllegalArgumentException("Invalid save name: " + name);
        }
        if (trimmed.toLowerCase(Locale.ROOT).endsWith(SAVE_EXTENSION)) {
            trimmed = trimmed.substring(0, trimmed.length() - SAVE_EXTENSION.length());
        }
        String sanitized = trimmed.replaceAll("\\s+", "_");
        if (!sanitized.matches("[A-Za-z0-9._-]+")) {
            throw new IllegalArgumentException("Save name contains unsupported characters: " + name);
        }
        return sanitized + SAVE_EXTENSION;
    }
}
