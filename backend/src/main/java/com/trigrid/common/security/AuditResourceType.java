package com.trigrid.common.security;

/**
 * Phase 11: kind of resource an audit event describes. Persisted in
 * {@code trigrid.audit_logs.resource_type}; names must stay in sync with the
 * CHECK constraint in {@code V13__phase11_audit_logging.sql}.
 */
public enum AuditResourceType {
    ORGANIZATION,
    ORGANIZATION_MEMBER,
    ORGANIZATION_INVITATION,
    WORKFLOW,
    INTEGRATION,
    CONNECTED_ACCOUNT,
    EXECUTION
}
