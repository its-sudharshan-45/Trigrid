package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists per-node step transitions. Each method is a short transaction so
 * external I/O in action handlers never runs while holding a database transaction.
 */
@Service
public class ExecutionStepService {

    private final ExecutionStepRepository stepRepository;
    private final ExecutionPayloadProcessor payloadProcessor;
    private final AttemptHistoryService attemptHistory;
    private final Clock clock;

    @Autowired
    public ExecutionStepService(
            ExecutionStepRepository stepRepository,
            ExecutionPayloadProcessor payloadProcessor,
            Clock clock,
            AttemptHistoryService attemptHistory) {
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.attemptHistory = attemptHistory;
    }

    public ExecutionStepService(
            ExecutionStepRepository stepRepository,
            ExecutionPayloadProcessor payloadProcessor,
            Clock clock) {
        this(stepRepository, payloadProcessor, clock, null);
    }

    @Transactional
    public ExecutionStep startStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input) {
        return startStep(executionId, nodeId, nodeType, nodeName, sequenceNo, input, 1, executionId + ":" + nodeId);
    }

    @Transactional
    public ExecutionStep startStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input,
            int maxAttempts,
            String operationKey) {
        return startStep(executionId, nodeId, nodeType, nodeName, sequenceNo, input, maxAttempts, operationKey, "", null);
    }

    /** Phase 6: step for one loop iteration / invocation of a node. */
    @Transactional
    public ExecutionStep startStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input,
            int maxAttempts,
            String operationKey,
            String invocationKey,
            String branchKey) {
        String inv = invocationKey == null ? "" : invocationKey;
        ExecutionStep step = stepRepository
                .findByExecutionIdAndNodeIdAndInvocationKey(executionId, nodeId, inv)
                .orElseGet(() -> new ExecutionStep(executionId, nodeId, nodeType, nodeName, sequenceNo));
        if (step.getStatus() != null && step.getStatus().isTerminal()) {
            return step;
        }
        JsonNode storedInput = payloadProcessor.prepareNode(input);
        step.setMaxAttempts(maxAttempts);
        step.setInvocationKey(inv);
        if (branchKey != null) step.setBranchKey(branchKey);
        String effectiveKey = operationKey;
        if (effectiveKey != null && !inv.isEmpty() && !effectiveKey.contains("#" + inv)) {
            effectiveKey = effectiveKey + "#" + inv;
        }
        if (effectiveKey != null) step.setOperationKey(effectiveKey);
        step.markRunning(storedInput, clock.instant());
        ExecutionStep saved = stepRepository.saveAndFlush(step);
        if (attemptHistory != null) {
            attemptHistory.startStepAttempt(executionId, saved.getId(), nodeId, saved.getAttempt());
        }
        return saved;
    }

    @Transactional
    public ExecutionStep retryStep(UUID stepId, String code, String message, FailureKind kind, Instant resumeAt) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus().isTerminal()) {
            return step;
        }
        Instant now = clock.instant();
        String safe = payloadProcessor.sanitizeMessage(message, 2000);
        step.markRetrying(code, safe, kind, resumeAt, now);
        ExecutionStep saved = stepRepository.saveAndFlush(step);
        if (attemptHistory != null) {
            attemptHistory.finishStepAttempt(saved.getExecutionId(), saved.getId(), saved.getNodeId(), saved.getAttempt(),
                    StepStatus.RETRYING, code, safe, kind, false);
        }
        return saved;
    }

    @Transactional
    public ExecutionStep failStep(UUID stepId, String code, String message, FailureKind kind) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus().isTerminal()) {
            return step;
        }
        String safe = payloadProcessor.sanitizeMessage(message, 2000);
        step.markFailed(code, safe, kind, clock.instant());
        ExecutionStep saved = stepRepository.saveAndFlush(step);
        if (attemptHistory != null) {
            attemptHistory.finishStepAttempt(saved.getExecutionId(), saved.getId(), saved.getNodeId(), saved.getAttempt(),
                    StepStatus.FAILED, code, safe, kind, false);
        }
        return saved;
    }

    @Transactional
    public void markStepUncertain(UUID stepId) {
        ExecutionStep step = requireStep(stepId);
        step.markUncertain(clock.instant());
        stepRepository.save(step);
        if (attemptHistory != null) {
            attemptHistory.markStepAttemptsUncertain(step.getExecutionId(), step.getNodeId());
        }
    }

    @Transactional
    public ExecutionStep completeStep(UUID stepId, JsonNode output) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus() == StepStatus.SUCCESS) {
            return step;
        }
        JsonNode storedOutput = payloadProcessor.prepareNode(output);
        step.markSucceeded(storedOutput, clock.instant());
        ExecutionStep saved = stepRepository.saveAndFlush(step);
        if (attemptHistory != null) {
            attemptHistory.finishStepAttempt(saved.getExecutionId(), saved.getId(), saved.getNodeId(), saved.getAttempt(),
                    StepStatus.SUCCESS, null, null, null, false);
        }
        return saved;
    }

    @Transactional
    public ExecutionStep failStep(UUID stepId, String errorCode, String errorMessage) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus().isTerminal()) {
            return step;
        }
        ExecutionStep failed = failStep(stepId, errorCode, errorMessage, null);
        return failed;
    }

    @Transactional
    public ExecutionStep skipStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input) {
        return skipStep(executionId, nodeId, nodeType, nodeName, sequenceNo, input, "", null);
    }

    /** Phase 6: skip one invocation of a node (loop iterations skip independently). */
    @Transactional
    public ExecutionStep skipStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input,
            String invocationKey,
            String branchKey) {
        String inv = invocationKey == null ? "" : invocationKey;
        Optional<ExecutionStep> existing =
                stepRepository.findByExecutionIdAndNodeIdAndInvocationKey(executionId, nodeId, inv);
        Instant now = clock.instant();
        if (existing.isPresent()) {
            ExecutionStep step = existing.get();
            if (!step.getStatus().isTerminal()) {
                step.markSkipped(payloadProcessor.prepareNode(input), now);
                return stepRepository.saveAndFlush(step);
            }
            return step;
        }
        ExecutionStep step = new ExecutionStep(executionId, nodeId, nodeType, nodeName, sequenceNo);
        step.setInvocationKey(inv);
        if (branchKey != null) step.setBranchKey(branchKey);
        step.markSkipped(payloadProcessor.prepareNode(input), now);
        return stepRepository.saveAndFlush(step);
    }

    @Transactional(readOnly = true)
    public Optional<ExecutionStep> findStep(UUID executionId, String nodeId) {
        return stepRepository.findByExecutionIdAndNodeId(executionId, nodeId);
    }

    @Transactional(readOnly = true)
    public List<ExecutionStep> findSteps(UUID executionId) {
        return stepRepository.findByExecutionIdOrderBySequenceNoAscIdAsc(executionId);
    }

    private ExecutionStep requireStep(UUID stepId) {
        return stepRepository
                .findById(stepId)
                .orElseThrow(() -> new IllegalStateException("Execution step not found: " + stepId));
    }
}
