package com.trigrid.common.security;

/**
 * Phase 11: auditable action types persisted in {@code trigrid.audit_logs.action_type}.
 * Lives in {@code common} (not the {@code audit} slice) so every module can
 * reference it through {@code common.port} without creating a slice cycle.
 * The names must stay in sync with the CHECK constraint in
 * {@code V13__phase11_audit_logging.sql}.
 */
public enum AuditActionType {
    ORGANIZATION_CREATED,
    ORGANIZATION_UPDATED,
    ORGANIZATION_DELETED,
    MEMBER_INVITED,
    MEMBER_JOINED,
    MEMBER_ROLE_CHANGED,
    MEMBER_REMOVED,
    MEMBER_LEFT,
    INVITATION_CANCELLED,
    INVITATION_REJECTED,
    WORKFLOW_CREATED,
    WORKFLOW_UPDATED,
    WORKFLOW_DELETED,
    WORKFLOW_ACTIVATED,
    WORKFLOW_DEACTIVATED,
    WORKFLOW_WEBHOOK_SECRET_ROTATED,
    INTEGRATION_CREATED,
    INTEGRATION_CONFIGURATION_UPDATED,
    INTEGRATION_ACTIVATED,
    INTEGRATION_DEACTIVATED,
    INTEGRATION_DELETED,
    CONNECTED_ACCOUNT_CONNECTED,
    CONNECTED_ACCOUNT_DISCONNECTED,
    EXECUTION_CANCEL_REQUESTED,
    EXECUTION_RETRY_REQUESTED,
    ACCESS_DENIED,
    AUTHORIZATION_FAILURE
}
