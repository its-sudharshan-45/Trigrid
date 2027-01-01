package com.trigrid.common.port;

import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import java.util.Map;
import java.util.UUID;

/**
 * Phase 11: centralized audit recording port, implemented by the
 * {@code audit} module. Other modules call this instead of depending on
 * audit persistence, which keeps the ArchUnit slice graph acyclic.
 *
 * <p>Two modes, mirroring the transaction requirements:</p>
 * <ul>
 *   <li>{@link #record} participates in the caller's transaction. Call it
 *       after the mutation has been flushed and before returning, so a
 *       rollback also rolls back the audit row (no false success events).</li>
 *   <li>{@link #recordDenied} runs in its own {@code REQUIRES_NEW}
 *       transaction, best-effort: it records access-denied / probe events
 *       that must survive the caller's rollback, and a recording failure
 *       never masks the original denial.</li>
 * </ul>
 *
 * <p>Metadata must never contain passwords, tokens, API keys, authorization
 * headers, secrets, or credential values; the implementation additionally
 * masks and truncates everything before persistence.</p>
 */
public interface AuditRecorderPort {

    void record(AuditEventCommand command);

    void recordDenied(AuditEventCommand command);

    /**
     * One audit event to persist. {@code actorId}/{@code organizationId}/
     * {@code resourceId} are raw UUIDs (no cross-module JPA associations);
     * {@code resourceName} is a display snapshot (may be null) and is masked
     * and truncated by the implementation.
     */
    record AuditEventCommand(
            UUID actorId,
            UUID organizationId,
            AuditActionType actionType,
            AuditResourceType resourceType,
            UUID resourceId,
            String resourceName,
            Map<String, Object> metadata) {

        public AuditEventCommand {
            metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        }

        public static AuditEventCommand of(
                UUID actorId,
                UUID organizationId,
                AuditActionType actionType,
                AuditResourceType resourceType,
                UUID resourceId,
                String resourceName) {
            return new AuditEventCommand(
                    actorId, organizationId, actionType, resourceType, resourceId, resourceName, Map.of());
        }

        public AuditEventCommand withMetadata(Map<String, Object> newMetadata) {
            return new AuditEventCommand(
                    actorId, organizationId, actionType, resourceType, resourceId, resourceName, newMetadata);
        }
    }
}
