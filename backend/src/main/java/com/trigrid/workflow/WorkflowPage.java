package com.trigrid.workflow;

import com.trigrid.workflow.dto.WorkflowSummaryResponse;
import java.util.List;

/**
 * One page of owner-scoped workflow summaries plus pagination metadata.
 */
public record WorkflowPage(
        List<WorkflowSummaryResponse> items,
        int page,
        int size,
        long totalElements,
        int totalPages) {

    public WorkflowPage {
        items = List.copyOf(items);
    }
}
