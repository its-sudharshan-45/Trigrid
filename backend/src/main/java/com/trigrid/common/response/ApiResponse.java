package com.trigrid.common.response;

import java.time.Instant;

public record ApiResponse<T>(
        boolean success,
        T data,
        PaginationMeta pagination,
        ErrorDetail error,
        Instant timestamp) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, null, Instant.now());
    }

    public static <T> ApiResponse<T> ok(T data, PaginationMeta pagination) {
        return new ApiResponse<>(true, data, pagination, null, Instant.now());
    }

    public static ApiResponse<Void> error(ErrorDetail error) {
        return new ApiResponse<>(false, null, null, error, Instant.now());
    }

    public record PaginationMeta(int page, int size, long totalElements, int totalPages) {}

    public record ErrorDetail(String code, String message, Object details, String traceId) {}
}

