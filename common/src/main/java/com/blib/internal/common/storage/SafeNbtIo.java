package com.blib.internal.common.storage;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Crash-safe reads and writes for BLib's save files.
 * <p>
 * Writes go to a temp file that is then moved over the real one, so a crash mid-save leaves the old file whole. A file
 * that fails to read is renamed aside, so the next save can never write empty data over it.
 */
@ApiStatus.Internal
public final class SafeNbtIo {

    private static final Logger LOGGER = LoggerFactory.getLogger(SafeNbtIo.class);

    private static final AtomicInteger FAILED_WRITES = new AtomicInteger();

    // Damaged files that could not be renamed aside (still locked by another program). Nothing may write over them
    // until they have been moved, or the only copy of the old data would be lost.
    private static final Set<Path> UNSAFE_TO_WRITE = ConcurrentHashMap.newKeySet();

    private SafeNbtIo() {
        throw new UnsupportedOperationException();
    }

    /**
     * Counts failed writes since the game started. Save code compares this before and after a save, and keeps its dirty
     * marks when it went up so the next save tries again.
     */
    public static int failedWrites() {
        return FAILED_WRITES.get();
    }

    /**
     * Reads a compressed tag. When the file is damaged it is renamed to {@code <name>.corrupt-<time>} and an empty tag
     * is returned.
     */
    public static CompoundTag read(Path path, String what) {
        var tag = readOrNull(path, what);
        return tag != null ? tag : new CompoundTag();
    }

    /**
     * Same as {@link #read}, but returns null when the file failed to read (and was set aside), so callers can tell a
     * damaged file from an empty one.
     */
    public static CompoundTag readOrNull(Path path, String what) {
        // A read that fails for a passing reason (another program holding the file for a moment) is tried again before
        // the file is set aside; only a file that is really damaged, or keeps failing, is quarantined.
        for (var attempt = 1;; attempt++) {
            try {
                return NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
            } catch (IOException | RuntimeException e) {
                var damaged = e instanceof RuntimeException
                    || e instanceof java.io.EOFException
                    || e instanceof java.util.zip.ZipException
                    || e instanceof java.io.UTFDataFormatException;

                if (!damaged && attempt < READ_ATTEMPTS) {
                    LOGGER.warn("Could not read {} from {} (attempt {}), trying again", what, path, attempt, e);

                    try {
                        Thread.sleep(50L * attempt);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }

                    continue;
                }

                LOGGER.error("Failed to read {} from {}", what, path, e);
                quarantine(path);
                return null;
            }
        }
    }

    private static final int READ_ATTEMPTS = 3;

    /**
     * Writes a compressed tag through a temp file. An empty tag deletes the file instead.
     *
     * @return true when the file on disk now matches the tag
     */
    public static boolean write(Path path, CompoundTag tag, String what) {
        if (!mayWrite(path)) {
            return false;
        }

        if (tag.isEmpty()) {
            try {
                Files.deleteIfExists(path);
                return true;
            } catch (IOException e) {
                LOGGER.error("Failed to delete empty {} file {}", what, path, e);
                FAILED_WRITES.incrementAndGet();
                return false;
            }
        }

        var temp = path.resolveSibling(path.getFileName() + ".tmp");

        try {
            Files.createDirectories(path.getParent());
            NbtIo.writeCompressed(tag, temp);

            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }

            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to save {} to {} - it will be tried again on the next save", what, path, e);
            FAILED_WRITES.incrementAndGet();

            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // the next save overwrites it
            }

            return false;
        }
    }

    /**
     * Renames a damaged file aside so it is kept for recovery and never overwritten.
     */
    public static void quarantine(Path path) {
        if (!moveAside(path)) {
            // Still locked: block every write to it until a later save manages to move it.
            UNSAFE_TO_WRITE.add(key(path));
        }
    }

    /**
     * Whether a save may write over this file. A damaged file that could not be renamed aside is tried again here;
     * while it still cannot be moved the write is refused (and counted as failed, so the data stays dirty for the next
     * save).
     */
    public static boolean mayWrite(Path path) {
        var key = key(path);

        if (!UNSAFE_TO_WRITE.contains(key)) {
            return true;
        }

        if (moveAside(path)) {
            UNSAFE_TO_WRITE.remove(key);
            return true;
        }

        LOGGER.error("Not saving over {}: the damaged copy could not be set aside yet, will try again next save", path);
        FAILED_WRITES.incrementAndGet();
        return false;
    }

    private static boolean moveAside(Path path) {
        if (!Files.exists(path)) {
            return true;
        }

        var aside = path.resolveSibling(path.getFileName() + ".corrupt-" + System.currentTimeMillis());

        try {
            Files.move(path, aside);
            LOGGER.error("Kept the damaged file as {}", aside);
            return true;
        } catch (IOException e) {
            LOGGER.error("Could not rename damaged file {}", path, e);
            return false;
        }
    }

    private static Path key(Path path) {
        return path.toAbsolutePath().normalize();
    }
}
