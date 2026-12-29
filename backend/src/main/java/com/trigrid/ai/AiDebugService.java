package com.trigrid.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.ai.dto.AiDtos.DebugExecutionResponse;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.config.TrigridProperties;
import com.trigrid.execution.ExecutionService;
import com.trigrid.execution.dto.ExecutionDetailResponse;
import com.trigrid.execution.dto.ExecutionLogResponse;
import com.trigrid.execution.dto.ExecutionPage;
import com.trigrid.execution.dto.ExecutionStepResponse;
import java.util.List;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Phase 9 (9.6): explains failed executions from sanitized execution context.
 * Trigger payloads and step inputs/outputs are never sent to the provider;
 * only status, node ids/types, error codes/messages (masked), attempt/retry
 * metadata, and masked log messages are included. The service never modifies
 * or reruns the execution.
 */
@Slf4j
@Service
public class AiDebugService {

    private static final int MAX_STEPS = 50;
    private static final int MAX_LOGS = 50;

    private final AiProvider aiProvider;
    private final AiPromptFactory promptFactory;
    private final AiResponseParser responseParser;
    private final ExecutionService executionService;
    private final AiRateLimiter rateLimiter;
    private final boolean configured;
    private final ObjectMapper objectMapper;

    /** Phase 10: optional in unit tests (null = legacy owner-only behavior). */
    private OrganizationAccessPort organizationAccessPort;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setOrganizationAccessPort(OrganizationAccessPort organizationAccessPort) {
        this.organizationAccessPort = organizationAccessPort;
    }

    public AiDebugService(AiProvider aiProvider, AiPromptFactory promptFactory,
                          AiResponseParser responseParser, ExecutionService executionService,
                          AiRateLimiter rateLimiter, TrigridProperties properties,
                          ObjectMapper objectMapper) {
        this.aiProvider = aiProvider;
        this.promptFactory = promptFactory;
        this.responseParser = responseParser;
        this.executionService = executionService;
        this.rateLimiter = rateLimiter;
        TrigridProperties.AiProperties ai = properties == null ? null : properties.ai();
        this.configured = ai != null && ai.configured();
        this.objectMapper = objectMapper;
    }

    public DebugExecutionResponse explain(UUID ownerId, UUID executionId) {
        if (!configured) {
            throw new TrigridException(ErrorCode.AI_NOT_CONFIGURED);
        }
        if (!rateLimiter.tryAcquire(ownerId)) {
            throw new TrigridException(ErrorCode.RATE_LIMITED);
        }
        // Owner/organization-scoped: throws 404 EXECUTION_NOT_FOUND for inaccessible executions.
        ExecutionDetailResponse detail = executionService.getDetail(ownerId, executionId);
        if (organizationAccessPort != null) {
            UUID orgId = executionService.organizationIdOfExecution(ownerId, executionId);
            if (orgId != null) {
                // Debugging is stricter than reading: VIEWERs get 403 here.
                organizationAccessPort.requirePermission(
                        ownerId, orgId, null, OrganizationPermission.DEBUG_EXECUTIONS);
            }
        }
        ExecutionPage<ExecutionLogResponse> logsPage =
                executionService.listLogs(ownerId, executionId, null, 0, MAX_LOGS);
        String context = buildContext(detail, logsPage.items());

        JsonNode parsed;
        try {
            AiProvider.Result result = aiProvider.complete(promptFactory.debugMessages(context));
            parsed = responseParser.parseObject(result.content());
        } catch (AiProviderException ex) {
            log.warn("AI debug explanation failed errorType={} status={}",
                    ex.getClass().getSimpleName(), ex.statusCode());
            throw new TrigridException(ErrorCode.AI_PROVIDER_ERROR,
                    ErrorCode.AI_PROVIDER_ERROR.defaultMessage(), ex);
        }
        return new DebugExecutionResponse(
                executionId,
                detail.status() == null ? null : detail.status().name(),
                detail.failedNodeId(),
                clean(AiResponseParser.textOrNull(parsed, "summary"), 2000),
                cleanList(AiResponseParser.stringList(parsed, "confirmedCauses")),
                cleanList(AiResponseParser.stringList(parsed, "possibleCauses")),
                cleanList(AiResponseParser.stringList(parsed, "suggestedActions")),
                clean(AiResponseParser.textOrNull(parsed, "retryAdvice"), 1000));
    }

    private String buildContext(ExecutionDetailResponse detail, List<ExecutionLogResponse> logs) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("executionId", detail.id().toString());
        if (detail.workflowName() != null) {
            root.put("workflowName", detail.workflowName());
        }
        if (detail.workflowVersion() != null) {
            root.put("workflowVersion", detail.workflowVersion());
        }
        root.put("status", detail.status() == null ? null : detail.status().name());
        root.put("failedNodeId", detail.failedNodeId());
        root.put("errorCode", detail.errorCode());
        root.put("errorMessage", promptFactory.maskText(detail.errorMessage(), 500));
        root.put("failureKind", detail.failureKind() == null ? null : detail.failureKind().name());
        root.put("currentAttempt", detail.currentAttempt());
        root.put("maxAttempts", detail.maxAttempts());
        if (detail.nextRetryAt() != null) {
            root.put("nextRetryAt", detail.nextRetryAt().toString());
        }
        ArrayNode steps = root.putArray("steps");
        List<ExecutionStepResponse> stepList = detail.steps() == null ? List.of() : detail.steps();
        for (ExecutionStepResponse step : stepList.subList(0, Math.min(MAX_STEPS, stepList.size()))) {
            ObjectNode item = steps.addObject();
            item.put("nodeId", step.nodeId());
            item.put("nodeType", step.nodeType());
            if (step.nodeName() != null) {
                item.put("nodeName", promptFactory.maskText(step.nodeName(), 200));
            }
            item.put("status", step.status() == null ? null : step.status().name());
            item.put("attempt", step.attempt());
            item.put("maxAttempts", step.maxAttempts());
            item.put("errorCode", step.errorCode());
            item.put("errorMessage", promptFactory.maskText(step.errorMessage(), 500));
            item.put("failureKind", step.failureKind() == null ? null : step.failureKind().name());
            item.put("outcomeUncertain", step.outcomeUncertain());
        }
        ArrayNode logArray = root.putArray("logs");
        for (ExecutionLogResponse log : logs.subList(0, Math.min(MAX_LOGS, logs.size()))) {
            ObjectNode item = logArray.addObject();
            item.put("level", log.level() == null ? null : log.level().name());
            item.put("stepNodeId", log.stepNodeId());
            item.put("message", promptFactory.maskText(log.message(), 500));
        }
        try {
            return objectMapper.writeValueAsString(root);
        } catch (Exception ex) {
            throw new TrigridException(ErrorCode.AI_PROVIDER_ERROR,
                    ErrorCode.AI_PROVIDER_ERROR.defaultMessage(), ex);
        }
    }

    private String clean(String value, int max) {
        if (value == null) {
            return null;
        }
        String masked = promptFactory.maskText(value, max);
        return masked.length() <= max ? masked : masked.substring(0, max);
    }

    private List<String> cleanList(List<String> values) {
        return values.stream().map(v -> clean(v, 500)).filter(v -> v != null && !v.isBlank()).toList();
    }
}
