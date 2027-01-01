package com.trigrid.common.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Request validation failed."),
    MALFORMED_JSON(HttpStatus.BAD_REQUEST, "Malformed JSON request body."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Invalid email or password."),
    CURRENT_PASSWORD_INCORRECT(HttpStatus.BAD_REQUEST, "Current password is incorrect."),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "Request method is not supported."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Content type is not supported."),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Access token expired."),
    TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Access token is invalid."),
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Refresh token is invalid."),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied."),
    ACCOUNT_LOCKED(HttpStatus.LOCKED, "Account is temporarily locked."),
    EMAIL_ALREADY_REGISTERED(HttpStatus.CONFLICT, "Email is already registered."),
    WORKFLOW_NOT_FOUND(HttpStatus.NOT_FOUND, "Workflow not found."),
    EXECUTION_NOT_FOUND(HttpStatus.NOT_FOUND, "Execution not found."),
    INTEGRATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Integration not found."),
    INTEGRATION_NAME_TAKEN(HttpStatus.CONFLICT, "Integration name is already in use."),
    WORKFLOW_NAME_TAKEN(HttpStatus.CONFLICT, "Workflow name is already in use."),
    VERSION_CONFLICT(HttpStatus.CONFLICT, "Workflow version conflict."),
    WORKFLOW_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "Workflow definition failed validation."),
    WORKFLOW_NOT_ACTIVE(HttpStatus.CONFLICT, "Workflow is not active."),
    INVALID_STATE_TRANSITION(HttpStatus.CONFLICT, "Invalid state transition."),
    INTEGRATION_IN_USE(HttpStatus.CONFLICT, "Integration is in use by an active workflow."),
    WEBHOOK_NOT_FOUND(HttpStatus.NOT_FOUND, "Webhook not found."),
    WEBHOOK_SIGNATURE_INVALID(HttpStatus.UNAUTHORIZED, "Webhook signature verification failed."),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "Payload exceeds maximum allowed size."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded."),
    AI_DRAFT_INVALID(HttpStatus.UNPROCESSABLE_ENTITY, "AI draft failed validation."),
    AI_PROVIDER_ERROR(HttpStatus.BAD_GATEWAY, "AI provider error."),
    AI_NOT_CONFIGURED(HttpStatus.SERVICE_UNAVAILABLE, "AI provider is not configured."),
    OAUTH_NOT_CONFIGURED(HttpStatus.CONFLICT, "OAuth provider is not configured."),
    OAUTH_PROVIDER_NOT_FOUND(HttpStatus.NOT_FOUND, "OAuth provider was not found."),
    OAUTH_STATE_INVALID(HttpStatus.BAD_REQUEST, "OAuth state is invalid or expired."),
    ACCOUNT_NOT_FOUND(HttpStatus.NOT_FOUND, "Connected account was not found."),
    ACCOUNT_IN_USE(HttpStatus.CONFLICT, "Connected account is in use by an active workflow."),
    ACCOUNT_RECONNECT_REQUIRED(HttpStatus.CONFLICT, "Connected account requires reconnection."),
    ORGANIZATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Organization not found."),
    ORGANIZATION_MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "Organization member not found."),
    MEMBER_ALREADY_EXISTS(HttpStatus.CONFLICT, "User is already a member of this organization."),
    INVITATION_NOT_FOUND(HttpStatus.NOT_FOUND, "Invitation not found."),
    INVITATION_INVALID(HttpStatus.BAD_REQUEST, "Invitation token is invalid."),
    INVITATION_EXPIRED(HttpStatus.GONE, "Invitation has expired."),
    INVITATION_ALREADY_EXISTS(HttpStatus.CONFLICT, "A pending invitation already exists for this email."),
    INVITATION_EMAIL_MISMATCH(HttpStatus.FORBIDDEN, "Invitation email does not match the authenticated user."),
    INVITATION_NOT_PENDING(HttpStatus.CONFLICT, "Invitation is no longer pending."),
    AUDIT_EVENT_NOT_FOUND(HttpStatus.NOT_FOUND, "Audit event not found."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}

