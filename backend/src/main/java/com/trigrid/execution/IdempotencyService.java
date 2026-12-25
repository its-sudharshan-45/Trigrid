package com.trigrid.execution;

import com.trigrid.config.ExecutionProperties;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotency records mirroring the executions unique index (authoritative).
 * Scope is the workflow id. Records expire after the configured retention and
 * may be pruned; the executions row is never deleted by pruning.
 */
@Service
public class IdempotencyService {

    private final IdempotencyRecordRepository repository;
    private final ExecutionProperties properties;
    private final Clock clock;

    public IdempotencyService(IdempotencyRecordRepository repository, ExecutionProperties properties, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.properties = Objects.requireNonNull(properties);
        this.clock = Objects.requireNonNull(clock);
    }

    public String scopeFor(UUID workflowId) {
        return String.valueOf(workflowId);
    }

    @Transactional
    public void record(UUID workflowId, String key, UUID executionId) {
        if (key == null || key.isBlank()) return;
        String scope = scopeFor(workflowId);
        if (repository.findByScopeAndIdempotencyKey(scope, key).isPresent()) return;
        try {
            repository.save(new IdempotencyRecord(
                    scope, key, executionId,
                    clock.instant().plusSeconds((long) properties.idempotencyRetentionDays() * 86400L)));
            repository.flush();
        } catch (DataIntegrityViolationException ignored) {
            // concurrent duplicate: executions unique index already picks the winner
        }
    }

    @Transactional(readOnly = true)
    public Optional<IdempotencyRecord> find(UUID workflowId, String key) {
        if (key == null) return Optional.empty();
        return repository.findByScopeAndIdempotencyKey(scopeFor(workflowId), key);
    }

    @Transactional
    public long pruneExpired() {
        return repository.deleteByExpiresAtBefore(clock.instant());
    }

    public static String normalizeKey(String key) {
        if (key == null) return null;
        String t = key.trim();
        return t.isEmpty() ? null : (t.length() > 255 ? t.substring(0, 255) : t);
    }
}
