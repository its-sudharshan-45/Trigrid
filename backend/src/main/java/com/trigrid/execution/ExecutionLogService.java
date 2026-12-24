package com.trigrid.execution;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.common.exception.FieldViolation;
import com.trigrid.common.exception.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns all writes to {@code execution_logs}. Message text and metadata are
 * always masked before storage.
 */
@Service
public class ExecutionLogService {

    public static final int MAX_MESSAGE_CHARS = 4000;
    public static final int MAX_PAGE_SIZE = 200;

    private final ExecutionLogRepository executionLogRepository;
    private final ExecutionPayloadProcessor payloadProcessor;
    private final Clock clock;

    public ExecutionLogService(
            ExecutionLogRepository executionLogRepository,
            ExecutionPayloadProcessor payloadProcessor,
            Clock clock) {
        this.executionLogRepository = Objects.requireNonNull(executionLogRepository, "executionLogRepository");
        this.payloadProcessor = Objects.requireNonNull(payloadProcessor, "payloadProcessor");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Transactional
    public void log(
            UUID executionId,
            UUID stepId,
            ExecutionLogLevel level,
            String message,
            JsonNode metadata) {
        if (executionId == null) {
            return;
        }
        ExecutionLogLevel resolvedLevel = level == null ? ExecutionLogLevel.INFO : level;
        String safeMessage = payloadProcessor.sanitizeMessage(message, MAX_MESSAGE_CHARS);
        if (safeMessage == null || safeMessage.isBlank()) {
            safeMessage = "(empty log message)";
        }
        JsonNode safeMetadata = metadata == null ? null : payloadProcessor.prepareNode(metadata);
        ExecutionLog entry = new ExecutionLog(
                executionId, stepId, resolvedLevel, safeMessage, safeMetadata, clock.instant());
        executionLogRepository.save(entry);
    }

    @Transactional
    public void info(UUID executionId, String message) {
        log(executionId, null, ExecutionLogLevel.INFO, message, null);
    }

    @Transactional(readOnly = true)
    public Page<ExecutionLog> list(UUID executionId, ExecutionLogLevel level, int page, int size) {
        if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ValidationException(List.of(
                    new FieldViolation("page", "must be zero or greater"),
                    new FieldViolation("size", "must be between 1 and " + MAX_PAGE_SIZE)));
        }
        PageRequest pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "id"));
        if (level == null) {
            return executionLogRepository.findByExecutionId(executionId, pageable);
        }
        return executionLogRepository.findByExecutionIdAndLevel(executionId, level, pageable);
    }

    public Instant now() {
        return clock.instant();
    }
}
