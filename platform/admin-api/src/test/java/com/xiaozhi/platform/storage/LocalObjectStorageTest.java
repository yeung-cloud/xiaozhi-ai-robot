package com.xiaozhi.platform.storage;

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalObjectStorageTest {
    @TempDir Path dir;

    @Test
    void persistsReplacesAndDeletes() throws IOException {
        ObjectStorage store = new LocalObjectStorage(dir);
        String key = "faces/a.json";
        store.put(key, new byte[]{1, 2});
        assertThat(new LocalObjectStorage(dir).get(key)).containsExactly(1, 2);
        store.put(key, new byte[]{3});
        assertThat(store.get(key)).containsExactly(3);
        store.delete(key);
        store.delete(key);
        assertThatThrownBy(() -> store.get(key)).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void rejectsTraversalAndSymlinks() throws IOException {
        Path root = dir.resolve("volume");
        ObjectStorage store = new LocalObjectStorage(root);
        for (String key : new String[]{"", "../x", "foo/../../x", "/x", "a//b", "a\\b", "."}) {
            assertThatIllegalArgumentException().isThrownBy(() -> store.put(key, new byte[0]));
        }
        Files.createSymbolicLink(root.resolve("escape"), dir);
        assertThatIOException().isThrownBy(() -> store.put("escape/x", new byte[0]));
        assertThatIOException().isThrownBy(() -> store.get("escape/x"));
        assertThatIOException().isThrownBy(() -> store.delete("escape/x"));
        assertThat(dir.resolve("x")).doesNotExist();
    }
}
