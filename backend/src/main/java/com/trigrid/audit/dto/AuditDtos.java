package com.trigrid.audit.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.audit.AuditLog;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Phase 11 audit DTOs. Entities never leave the service layer. */
public final class AuditDtos {

    private AuditDtos() {}

    @Schema(description = "One persisted audit event (append-only; metadata is masked before storage)")
    public record AuditEventResponse(
            UUID id,
            UUID organizationId,
            UUID actorId,
            String actorEmail,
            String actorDisplayName,
            AuditActionType actionType,
            AuditResourceType resourceType,
            UUID resourceId,
            String resourceName,
            String description,
            JsonNode metadata,
            String requestId,
            Instant createdAt) {

        public static AuditEventResponse from(AuditLog event) {
            return new AuditEventResponse(
                    event.getId(),
                    event.getOrganizationId(),
                    event.getActorId(),
                    event.getActorEmail(),
                    event.getActorDisplayName(),
                    event.getActionType(),
                    event.getResourceType(),
                    event.getResourceId(),
                    event.getResourceName(),
                    event.getDescription(),
                    event.getMetadata(),
                    event.getRequestId(),
                    event.getCreatedAt());
        }
    }

    /** Service-layer page carrier, mapped to ApiResponse pagination by the controller. */
    public record AuditEventPage(
            List<AuditEventResponse> items, int page, int size, long totalElements, int totalPages) {}
}
