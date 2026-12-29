package com.trigrid.organization;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.common.exception.ErrorCode;
import com.trigrid.common.exception.TrigridException;
import com.trigrid.common.port.OrganizationAccessPort;
import com.trigrid.common.security.OrganizationPermission;
import com.trigrid.config.TrigridProperties;
import com.trigrid.workflow.ScheduleTriggerCalculator;
import com.trigrid.workflow.WebhookTokenService;
import com.trigrid.workflow.Workflow;
import com.trigrid.workflow.WorkflowDefinitionJsonMapper;
import com.trigrid.workflow.WorkflowRepository;
import com.trigrid.workflow.WorkflowService;
import com.trigrid.workflow.WorkflowTriggerManager;
import com.trigrid.workflow.WorkflowValidator;
import com.trigrid.workflow.WorkflowVersionRepository;
import java.lang.reflect.Field;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Phase 10 resource isolation at the service layer: cross-organization access is
 * hidden (404) and insufficient role is denied (403), even for direct API calls.
 */
class Phase10ResourceIsolationTest {

    private static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID ACTOR = UUID.fromString("22222222-2222-2222-2222-222222222222");
    private static final UUID ORG = UUID.fromString("55555555-5555-5555-5555-555555555555");
    private static final UUID WORKFLOW_ID = UUID.fromString("66666666-6666-6666-6666-666666666666");

    private static void setId(Object entity, UUID id) {
        try {
            Field f = Workflow.class.getDeclaredField("id");
            f.setAccessible(true);
            f.set(entity, id);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Workflow orgWorkflow() {
        Workflow w = new Workflow(OWNER, ORG, "Shared", null);
        setId(w, WORKFLOW_ID);
        return w;
    }

    private WorkflowService serviceWithPort(WorkflowRepository repo, OrganizationAccessPort port) {
        ObjectMapper mapper = new ObjectMapper()
                .setSerializationInclusion(JsonInclude.Include.NON_NULL)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        TrigridProperties props = new TrigridProperties(
                "inprocess", "http://localhost:8080", null, null, null, null, null);
        WorkflowService service = new WorkflowService(
                repo,
                mock(WorkflowVersionRepository.class),
                mock(WorkflowValidator.class),
                new WorkflowDefinitionJsonMapper(mapper),
                new WorkflowTriggerManager(new WebhookTokenService(new SecureRandom(), props),
                        new ScheduleTriggerCalculator()),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        service.setOrganizationAccessPort(port);
        return service;
    }

    @Test
    void crossOrganizationWorkflowAccess_hiddenAs404() {
        WorkflowRepository repo = mock(WorkflowRepository.class);
        when(repo.findByIdAndDeletedAtIsNull(WORKFLOW_ID)).thenReturn(Optional.of(orgWorkflow()));
        OrganizationAccessPort port = mock(OrganizationAccessPort.class);
        when(port.isMember(ACTOR, ORG)).thenReturn(false);
        WorkflowService service = serviceWithPort(repo, port);

        assertThatThrownBy(() -> service.get(ACTOR, WORKFLOW_ID))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.errorCode())
                                .isEqualTo(ErrorCode.WORKFLOW_NOT_FOUND));
    }

    @Test
    void viewerMember_cannotMutateWorkflow_403() {
        WorkflowRepository repo = mock(WorkflowRepository.class);
        when(repo.findByIdAndDeletedAtIsNull(WORKFLOW_ID)).thenReturn(Optional.of(orgWorkflow()));
        OrganizationAccessPort port = mock(OrganizationAccessPort.class);
        when(port.isMember(ACTOR, ORG)).thenReturn(true);
        doThrow(new TrigridException(ErrorCode.ACCESS_DENIED))
                .when(port).requirePermission(ACTOR, ORG, OWNER, OrganizationPermission.MANAGE_WORKFLOWS);
        WorkflowService service = serviceWithPort(repo, port);

        assertThatThrownBy(() -> service.delete(ACTOR, WORKFLOW_ID))
                .isInstanceOfSatisfying(TrigridException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.errorCode())
                                .isEqualTo(ErrorCode.ACCESS_DENIED));
    }
}
