package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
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
    private final Clock clock;

    public ExecutionStepService(
            ExecutionStepRepository stepRepository,
            ExecutionPayloadProcessor payloadProcessor,
            Clock clock) {
        this.stepRepository = Objects.requireNonNull(stepRepository, "stepRepository");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public ExecutionStep startStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input) {
        ExecutionStep step = stepRepository
                .findByExecutionIdAndNodeId(executionId, nodeId)
                .orElseGet(() -> new ExecutionStep(executionId, nodeId, nodeType, nodeName, sequenceNo));
        if (step.getStatus() != null && step.getStatus().isTerminal()) {
            return step;
        }
        JsonNode storedInput = payloadProcessor.prepareNode(input);
        step.markRunning(storedInput, clock.instant());
        return stepRepository.saveAndFlush(step);
    }

    @Transactional
    public ExecutionStep completeStep(UUID stepId, JsonNode output) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus() == StepStatus.SUCCESS) {
            return step;
        }
        JsonNode storedOutput = payloadProcessor.prepareNode(output);
        step.markSucceeded(storedOutput, clock.instant());
        return stepRepository.saveAndFlush(step);
    }

    @Transactional
    public ExecutionStep failStep(UUID stepId, String errorCode, String errorMessage) {
        ExecutionStep step = requireStep(stepId);
        if (step.getStatus().isTerminal()) {
            return step;
        }
        String safeMessage = payloadProcessor.sanitizeMessage(errorMessage, 2000);
        step.markFailed(errorCode, safeMessage, clock.instant());
        return stepRepository.saveAndFlush(step);
    }

    @Transactional
    public ExecutionStep skipStep(
            UUID executionId,
            String nodeId,
            String nodeType,
            String nodeName,
            int sequenceNo,
            JsonNode input) {
        Optional<ExecutionStep> existing = stepRepository.findByExecutionIdAndNodeId(executionId, nodeId);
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
