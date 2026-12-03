package com.orderflow.common.contract;

import java.util.List;

/**
 * Canonical paginated collection payload wrapped inside {@link ApiResponse}.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last
) {
    public static <T> PageResponse<T> of(
            List<T> content,
            int page,
            int size,
            long totalElements,
            int totalPages,
            boolean first,
            boolean last
    ) {
        return new PageResponse<>(
                content == null ? List.of() : List.copyOf(content),
                page,
                size,
                totalElements,
                totalPages,
                first,
                last
        );
    }
}
