package splittheline.simulator;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * The directory that holds every run's databases while it lives. It belongs to one process at a time.
 * Whatever a killed process left in it is deleted when the next one starts.
 */
final class Workspace implements AutoCloseable {
    private static final String LOCK = "in-use.lock";
    private static final String RUN_PREFIX = "run-";

    private final Path root;
    private final FileChannel channel;

    Workspace(Path root) throws IOException {
        this.root = Files.createDirectories(root);
        this.channel = FileChannel.open(root.resolve(LOCK),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            FileLock lock = channel.tryLock();
            if (lock == null) {
                throw new IOException("another process is using the simulator's storage");
            }
            deleteLeftovers();
        } catch (OverlappingFileLockException e) {
            channel.close();
            throw new IOException("the simulator's storage is already in use here", e);
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    /** A new empty directory with a name of the server's own choosing. */
    Path newDirectory() throws IOException {
        return Files.createTempDirectory(root, RUN_PREFIX);
    }

    private void deleteLeftovers() throws IOException {
        List<Path> leftovers;
        try (Stream<Path> children = Files.list(root)) {
            leftovers = children.filter(child -> Files.isDirectory(child)
                    && child.getFileName().toString().startsWith(RUN_PREFIX)).toList();
        }
        for (Path leftover : leftovers) {
            try (Stream<Path> files = Files.walk(leftover)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) {
                    Files.delete(file);
                }
            }
        }
    }

    @Override
    public void close() throws IOException {
        channel.close();
    }
}
