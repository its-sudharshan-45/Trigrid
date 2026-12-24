package com.trigrid.trigger;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.response.ApiResponse;
import com.trigrid.common.security.AuthenticatedUser;
import com.trigrid.config.OpenApiConfig;
import com.trigrid.execution.Execution;
import com.trigrid.trigger.dto.ExecutionStartedResponse;
import com.trigrid.trigger.dto.RunWorkflowRequest;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code POST /api/workflows/{id}/run} — manual execution entry point. */
@RestController
@RequestMapping("/api/workflows")
@SecurityRequirement(name = OpenApiConfig.BEARER_AUTH_SCHEME)
public class WorkflowRunController {

    private final TriggerService triggerService;

    public WorkflowRunController(TriggerService triggerService) {
        this.triggerService = triggerService;
    }

    @PostMapping("/{id}/run")
    public ResponseEntity<ApiResponse<ExecutionStartedResponse>> run(
            @AuthenticationPrincipal AuthenticatedUser currentUser,
            @PathVariable UUID id,
            @RequestBody(required = false) RunWorkflowRequest request,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String idempotencyKeyHeader,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKeyHeaderAlt) {
        JsonNode payload = unwrapPayload(request == null ? null : request.payload());
        Integer version = request == null ? null : request.version();
        String idempotencyKey = firstNonBlank(idempotencyKeyHeader, idempotencyKeyHeaderAlt);

        TriggerService.ExecutionCreationResult result = triggerService.fire(
                new TriggerService.TriggerRequest(
                        id, "MANUAL", payload, idempotencyKey, currentUser.id(), version));
        ExecutionStartedResponse data = new ExecutionStartedResponse(
                result.executionId(), result.status(), result.duplicate());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(ApiResponse.ok(data));
    }

    /**
     * The documented example nests the effective body as {@code payload.body};
     * unwrap that single-key shape so both {@code {"payload":{"email":...}}} and
     * {@code {"payload":{"body":{"email":...}}}} expose {@code trigger.body.email}.
     */
    private static JsonNode unwrapPayload(JsonNode payload) {
        if (payload == null || payload.isNull() || payload.isMissingNode()) {
            return Execution.emptyPayload();
        }
        JsonNode copy = payload.deepCopy();
        if (copy.isObject() && copy.size() == 1 && copy.has("body")) {
            JsonNode body = copy.get("body");
            return body == null || body.isNull() || body.isMissingNode()
                    ? Execution.emptyPayload()
                    : body.deepCopy();
        }
        return copy;
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second != null && !second.isBlank() ? second : null;
    }
}
