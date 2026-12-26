package com.trigrid.integration;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** Owner-scoped persistence for integration request history. */
public interface IntegrationRequestRepository extends JpaRepository<IntegrationRequest, UUID> {

    Page<IntegrationRequest> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId, Pageable pageable);

    Page<IntegrationRequest> findByOwnerIdAndDirectionOrderByCreatedAtDesc(
            UUID ownerId, String direction, Pageable pageable);

    Page<IntegrationRequest> findByOwnerIdAndExecutionIdOrderByCreatedAtDesc(
            UUID ownerId, UUID executionId, Pageable pageable);

    Page<IntegrationRequest> findByOwnerIdAndWorkflowIdOrderByCreatedAtDesc(
            UUID ownerId, UUID workflowId, Pageable pageable);
}
