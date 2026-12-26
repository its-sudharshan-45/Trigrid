package com.trigrid.execution;

import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.ValidationException;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.execution.dto.ExecutionAttemptResponse;
import com.trigrid.execution.dto.ExecutionDetailResponse;
import com.trigrid.execution.dto.ExecutionLogResponse;
import com.trigrid.execution.dto.ExecutionPage;
import com.trigrid.execution.dto.ExecutionSummaryResponse;
import com.trigrid.execution.dto.ReliabilityStatsResponse;
import com.trigrid.execution.dto.StepAttemptResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Owner-scoped execution read APIs: list, detail, logs, and per-workflow history. */
@RestController
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class ExecutionController {

    private final ExecutionService executionService;
    private final ReliabilityService reliabilityService;

    public ExecutionController(ExecutionService executionService, ReliabilityService reliabilityService) {
        this.executionService = Objects.requireNonNull(executionService, "executionService");
        this.reliabilityService = Objects.requireNonNull(reliabilityService, "reliabilityService");
    }

    // Must be declared before /{id} routes conceptually; Spring prefers literal segments anyway.
    @GetMapping("/api/executions/failed")
    public ApiResponse<List<ExecutionSummaryResponse>> failed(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return toResponse(reliabilityService.failed(currentUser.id(), page, size));
    }

    @GetMapping("/api/executions/reliability")
    public ApiResponse<ReliabilityStatsResponse> reliability(
            @AuthenticationPrincipal AuthenticatedUser currentUser) {
        return ApiResponse.ok(reliabilityService.stats(currentUser.id()));
    }

    @GetMapping("/api/executions/{id}/attempts")
    public ApiResponse<List<ExecutionAttemptResponse>> attempts(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(reliabilityService.attempts(currentUser.id(), id));
    }

    @GetMapping("/api/executions/{id}/retries")
    public ApiResponse<List<StepAttemptResponse>> retries(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(reliabilityService.retries(currentUser.id(), id));
    }

    @PostMapping("/api/executions/{id}/cancel")
    public ApiResponse<ExecutionSummaryResponse> cancel(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        Execution e = reliabilityService.cancel(currentUser.id(), id);
        return ApiResponse.ok(new ExecutionSummaryResponse(e.getId(), e.getWorkflowId(), null, null,
                e.getStatus(), e.getTriggerType(), e.getFailedNodeId(), e.getErrorCode(), e.getStartedAt(),
                e.getFinishedAt(), e.getDurationMs(), e.getCreatedAt(), e.getCurrentAttempt(),
                e.getMaxAttempts(), e.getNextRetryAt(), e.getFailureKind(), e.getRetryOfExecutionId(),
                e.getParentExecutionId(), e.getParentNodeId(), e.getDepth()));
    }

    @PostMapping("/api/executions/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ApiResponse<java.util.Map<String, Object>> retry(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        var creation = reliabilityService.retry(currentUser.id(), id);
        return ApiResponse.ok(java.util.Map.of(
                "executionId", creation.executionId().toString(),
                "status", creation.status().name(),
                "duplicate", creation.duplicate(),
                "retryOfExecutionId", id.toString()));
    }

    @GetMapping("/api/executions")
    public ApiResponse<List<ExecutionSummaryResponse>> list(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @RequestParam(required = false) UUID workflowId,
            @RequestParam(required = false) ExecutionStatus status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        ExecutionPage<ExecutionSummaryResponse> result = executionService.list(
                currentUser.id(),
                workflowId,
                status,
                parseInstant("from", from),
                parseInstant("to", to),
                page,
                size);
        return toResponse(result);
    }

    @GetMapping("/api/executions/{id}")
    public ApiResponse<ExecutionDetailResponse> get(
            @AuthenticationPrincipal AuthenticatedUser currentUser, @PathVariable UUID id) {
        return ApiResponse.ok(executionService.getDetail(currentUser.id(), id));
    }

    @GetMapping("/api/executions/{id}/logs")
    public ApiResponse<List<ExecutionLogResponse>> logs(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @RequestParam(required = false) ExecutionLogLevel level,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "100") int size) {
        ExecutionPage<ExecutionLogResponse> result =
                executionService.listLogs(currentUser.id(), id, level, page, size);
        return ApiResponse.ok(
                result.items(),
                new ApiResponse.PaginationMeta(
                        result.page(), result.size(), result.totalElements(), result.totalPages()));
    }

    @GetMapping("/api/workflows/{id}/executions")
    public ApiResponse<List<ExecutionSummaryResponse>> listForWorkflow(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @RequestParam(required = false) ExecutionStatus status,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        ExecutionPage<ExecutionSummaryResponse> result = executionService.listForWorkflow(
                currentUser.id(),
                id,
                status,
                parseInstant("from", from),
                parseInstant("to", to),
                page,
                size);
        return toResponse(result);
    }

    private static Instant parseInstant(String field, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            // try offset and local forms below
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
            // try local form below
        }
        try {
            return LocalDateTime.parse(trimmed).toInstant(ZoneOffset.UTC);
        } catch (DateTimeParseException ex) {
            throw new ValidationException(
                    List.of(new FieldViolation(field, "must be an ISO-8601 date-time")));
        }
    }

    private static ApiResponse<List<ExecutionSummaryResponse>> toResponse(
            ExecutionPage<ExecutionSummaryResponse> result) {
        return ApiResponse.ok(
                result.items(),
                new ApiResponse.PaginationMeta(
                        result.page(), result.size(), result.totalElements(), result.totalPages()));
    }
}
