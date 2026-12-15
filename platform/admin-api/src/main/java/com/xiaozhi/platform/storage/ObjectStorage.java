package com.xiaozhi.platform.storage;

import java.io.IOException;

/** Small objects such as face JSON and thumbnails. Keys are relative, server-generated paths. */
public interface ObjectStorage {
    void put(String key, byte[] bytes) throws IOException;
    byte[] get(String key) throws IOException;
    void delete(String key) throws IOException;

    static String checkKey(String key) {
        if (key == null || key.isEmpty() || key.length() > 512) throw new IllegalArgumentException("Invalid key");
        for (String segment : key.split("/", -1)) {
            if (!segment.matches("[A-Za-z0-9_-][A-Za-z0-9._-]{0,127}")) {
                throw new IllegalArgumentException("Invalid key segment");
            }
        }
        return key;
    }
}
