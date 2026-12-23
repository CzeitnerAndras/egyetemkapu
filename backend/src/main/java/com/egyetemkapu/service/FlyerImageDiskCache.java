package com.egyetemkapu.service;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

final class FlyerImageDiskCache {

    static final long MAX_BYTES = 4L * 1024 * 1024 * 1024;
    private static final Pattern FILE_NAME = Pattern.compile("\\d+-\\d+\\.(full|w320)");

    private final Path root;
    private final AtomicLong bytes = new AtomicLong();

    FlyerImageDiskCache(Path root) {
        this.root = root;
        try {
            Files.createDirectories(root);
            try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
                for (Path path : stream) {
                    if (Files.isRegularFile(path) && FILE_NAME.matcher(path.getFileName().toString()).matches()) {
                        bytes.addAndGet(Files.size(path));
                    }
                }
            }
        } catch (IOException ignored) {
            // Keep serving from memory and the network if the cache directory is unavailable.
        }
    }

    byte[] read(String fileName) {
        Path path = resolve(fileName);
        if (path == null) {
            return null;
        }
        try {
            if (!Files.isRegularFile(path)) {
                return null;
            }
            byte[] body = Files.readAllBytes(path);
            return body.length >= 32 ? body : null;
        } catch (IOException e) {
            return null;
        }
    }

    void write(String fileName, byte[] body) {
        Path path = resolve(fileName);
        if (path == null || body == null || body.length < 32) {
            return;
        }
        Path temp = null;
        try {
            Files.createDirectories(root);
            temp = Files.createTempFile(root, fileName, ".tmp");
            Files.write(temp, body);
            long previous = Files.isRegularFile(path) ? Files.size(path) : 0;
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicFailed) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
            bytes.addAndGet(body.length - previous);
            prune();
        } catch (IOException ignored) {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignoredToo) {
                    // Temp files are leftover only if the cache directory is not writable.
                }
            }
        }
    }

    void evictFlyer(long flyerId) {
        if (root == null || !Files.isDirectory(root)) {
            return;
        }
        String prefix = flyerId + "-";
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                if (!name.startsWith(prefix) || !FILE_NAME.matcher(name).matches()) {
                    continue;
                }
                long size = Files.isRegularFile(path) ? Files.size(path) : 0;
                Files.deleteIfExists(path);
                bytes.addAndGet(-size);
            }
        } catch (IOException ignored) {
            // A leftover file is fetched again on the next miss.
        }
    }

    static String fullName(long flyerId, int pageNumber) {
        return flyerId + "-" + pageNumber + ".full";
    }

    static String thumbName(long flyerId, int pageNumber) {
        return flyerId + "-" + pageNumber + ".w320";
    }

    private Path resolve(String fileName) {
        if (fileName == null || !FILE_NAME.matcher(fileName).matches()) {
            return null;
        }
        Path path = root.resolve(fileName).normalize();
        return path.startsWith(root) ? path : null;
    }

    private void prune() {
        if (bytes.get() <= MAX_BYTES || !Files.isDirectory(root)) {
            return;
        }
        List<Path> files = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(root)) {
            for (Path path : stream) {
                if (Files.isRegularFile(path) && FILE_NAME.matcher(path.getFileName().toString()).matches()) {
                    files.add(path);
                }
            }
            files.sort(Comparator.comparingLong(this::modified));
            for (Path path : files) {
                if (bytes.get() <= MAX_BYTES) {
                    return;
                }
                long size = Files.size(path);
                Files.deleteIfExists(path);
                bytes.addAndGet(-size);
            }
        } catch (IOException ignored) {
            // The next write retries the prune.
        }
    }

    private long modified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}
