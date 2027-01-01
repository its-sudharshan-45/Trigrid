package com.trigrid.audit;

import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import java.util.Locale;

/**
 * Phase 11: single source of human-readable audit descriptions. Call sites
 * never compose prose (and never interpolate secrets); the recorder passes a
 * masked, truncated resource display name here.
 */
public final class AuditDescriptions {

    private AuditDescriptions() {}

    public static String describe(AuditActionType action, AuditResourceType resourceType, String resourceName) {
        String subject = subject(resourceType, resourceName);
        return switch (action) {
            case ORGANIZATION_CREATED -> subject + " was created";
            case ORGANIZATION_UPDATED -> subject + " was updated";
            case ORGANIZATION_DELETED -> subject + " was deleted";
            case MEMBER_INVITED -> "A member was invited to " + subject;
            case MEMBER_JOINED -> subject + " joined the organization";
            case MEMBER_ROLE_CHANGED -> "The role of " + subject + " was changed";
            case MEMBER_REMOVED -> subject + " was removed from the organization";
            case MEMBER_LEFT -> subject + " left the organization";
            case INVITATION_CANCELLED -> subject + " was cancelled";
            case INVITATION_REJECTED -> subject + " was rejected";
            case WORKFLOW_CREATED -> subject + " was created";
            case WORKFLOW_UPDATED -> subject + " was updated";
            case WORKFLOW_DELETED -> subject + " was deleted";
            case WORKFLOW_ACTIVATED -> subject + " was activated";
            case WORKFLOW_DEACTIVATED -> subject + " was deactivated";
            case WORKFLOW_WEBHOOK_SECRET_ROTATED -> "The webhook credential of " + subject + " was rotated";
            case INTEGRATION_CREATED -> subject + " was created";
            case INTEGRATION_CONFIGURATION_UPDATED -> "The configuration of " + subject + " was updated";
            case INTEGRATION_ACTIVATED -> subject + " was activated";
            case INTEGRATION_DEACTIVATED -> subject + " was deactivated";
            case INTEGRATION_DELETED -> subject + " was deleted";
            case CONNECTED_ACCOUNT_CONNECTED -> subject + " was connected";
            case CONNECTED_ACCOUNT_DISCONNECTED -> subject + " was disconnected";
            case EXECUTION_CANCEL_REQUESTED -> "Cancellation was requested for " + subject;
            case EXECUTION_RETRY_REQUESTED -> "A manual retry was requested for " + subject;
            case ACCESS_DENIED -> "Access was denied for " + subject;
            case AUTHORIZATION_FAILURE -> "An unauthorized request targeted " + subject;
        };
    }

    private static String subject(AuditResourceType resourceType, String resourceName) {
        if (resourceName != null && !resourceName.isBlank()) {
            return "'" + resourceName + "'";
        }
        if (resourceType == null) {
            return "A resource";
        }
        return switch (resourceType) {
            case ORGANIZATION -> "An organization";
            case ORGANIZATION_MEMBER -> "A member";
            case ORGANIZATION_INVITATION -> "An invitation";
            case WORKFLOW -> "A workflow";
            case INTEGRATION -> "An integration";
            case CONNECTED_ACCOUNT -> "A connected account";
            case EXECUTION -> "An execution";
        };
    }

    /** Title-cased fallback label for UI/logging symmetry with enum names. */
    public static String humanize(String enumName) {
        if (enumName == null) {
            return "";
        }
        String[] words = enumName.toLowerCase(Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word);
        }
        return out.toString();
    }
}
