package dev.terraprime.platform.web.dto;

import java.util.List;

public record PagedResponse<T>(
        List<T> items,
        int page,
        int size,
        long totalElements,
        int totalPages
) {
    public static <T> PagedResponse<T> of(List<T> items, int page, int size, long total) {
        int totalPages = size <= 0 ? 1 : (int) Math.ceil((double) total / size);
        return new PagedResponse<>(items, page, size, total, Math.max(totalPages, 1));
    }
}
