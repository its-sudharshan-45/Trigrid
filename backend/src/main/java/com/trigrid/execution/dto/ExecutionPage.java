package com.trigrid.execution.dto;

import java.util.List;

/** Service-layer pagination carrier, converted to ApiResponse.PaginationMeta by the controller. */
public record ExecutionPage<T>(
        List<T> items, int page, int size, long totalElements, int totalPages) {}
