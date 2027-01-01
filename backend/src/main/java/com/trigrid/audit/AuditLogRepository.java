package com.trigrid.audit;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/**
 * Phase 11: audit persistence. Append-only in practice: {@link AuditService}
 * only ever saves rows and reads them back; no update/delete is exposed.
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID>, JpaSpecificationExecutor<AuditLog> {

    Optional<AuditLog> findByIdAndOrganizationId(UUID id, UUID organizationId);
}
