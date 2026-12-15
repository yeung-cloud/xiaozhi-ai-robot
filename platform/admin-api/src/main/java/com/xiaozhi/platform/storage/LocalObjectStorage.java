package com.xiaozhi.platform.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class LocalObjectStorage implements ObjectStorage {
    private final Path root;

    LocalObjectStorage(Path directory) throws IOException {
        root = Files.createDirectories(directory).toRealPath();
    }

    private Path resolve(String key) throws IOException {
        Path path = root;
        for (String segment : ObjectStorage.checkKey(key).split("/")) {
            path = path.resolve(segment);
            if (Files.isSymbolicLink(path)) throw new IOException("Symlinks are forbidden");
        }
        return path;
    }

    @Override
    public void put(String key, byte[] bytes) throws IOException {
        Path target = resolve(key);
        Path dir = Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(dir, ".upload-", ".tmp");
        try {
            Files.write(temp, bytes);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override
    public byte[] get(String key) throws IOException {
        return Files.readAllBytes(resolve(key));
    }

    @Override
    public void delete(String key) throws IOException {
        Path path = resolve(key);
        if (!Files.isDirectory(path)) Files.deleteIfExists(path);
    }
}
