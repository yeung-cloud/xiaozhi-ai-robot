package com.xiaozhi.platform;

import java.util.List;

public record Slice<T>(List<T> items, boolean more) {
    public static <T> Slice<T> of(List<T> rows, int size) {
        return new Slice<>(rows.stream().limit(size).toList(), rows.size() > size);
    }
}
