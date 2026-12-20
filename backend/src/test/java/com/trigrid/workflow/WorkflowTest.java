package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EDITOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void constructor_startsWithDraftDefaults_andTracksMetadata() {
        Workflow workflow = new Workflow(OWNER_ID, "Customer Onboarding", "Welcome customers");

        assertThat(workflow.getOwnerId()).isEqualTo(OWNER_ID);
        assertThat(workflow.getName()).isEqualTo("Customer Onboarding");
        assertThat(workflow.getDescription()).isEqualTo("Welcome customers");
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.DRAFT);
        assertThat(workflow.getLatestVersion()).isEqualTo(1);
        assertThat(workflow.getActiveVersion()).isNull();
        assertThat(workflow.getDeletedAt()).isNull();
        assertThat(workflow.getVersions()).isEmpty();
        assertThat(workflow.getTriggers()).isEmpty();
    }

    @Test
    void updateDetails_replacesNameAndDescription() {
        Workflow workflow = new Workflow(OWNER_ID, "Old", "Old description");

        workflow.updateDetails("New", null);

        assertThat(workflow.getName()).isEqualTo("New");
        assertThat(workflow.getDescription()).isNull();
    }

    @Test
    void addVersion_linksVersion_andAdvancesLatestVersion() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, JsonNodeFactory.instance.objectNode(), "initial", EDITOR_ID);
        WorkflowVersion second = new WorkflowVersion(
                workflow, 2, JsonNodeFactory.instance.objectNode(), "update", EDITOR_ID);

        workflow.addVersion(first);
        workflow.addVersion(second);
        workflow.addVersion(second);

        assertThat(workflow.getVersions()).containsExactly(first, second);
        assertThat(workflow.getLatestVersion()).isEqualTo(2);
    }

    @Test
    void addVersion_rejectsVersionFromAnotherWorkflow() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        Workflow other = new Workflow(OWNER_ID, "Other", null);
        WorkflowVersion foreign = new WorkflowVersion(
                other, 1, JsonNodeFactory.instance.objectNode(), null, EDITOR_ID);

        assertThatThrownBy(() -> workflow.addVersion(foreign))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workflow");
    }

    @Test
    void recordLatestVersion_requiresStrictlyNewerVersion() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);

        assertThatThrownBy(() -> workflow.recordLatestVersion(1))
                .isInstanceOf(IllegalArgumentException.class);

        workflow.recordLatestVersion(2);
        assertThat(workflow.getLatestVersion()).isEqualTo(2);
    }

    @Test
    void activate_andDeactivate_changeStatusAndActiveVersion() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, JsonNodeFactory.instance.objectNode(), null, EDITOR_ID);

        workflow.activate(version);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.ACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(version);

        workflow.deactivate();
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.INACTIVE);
        assertThat(workflow.getActiveVersion()).isSameAs(version);
    }

    @Test
    void softDelete_marksDeletedTimestamp_andInactivatesWorkflow() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        Instant deletedAt = Instant.parse("2026-12-19T10:15:30Z");

        workflow.softDelete(deletedAt);

        assertThat(workflow.getDeletedAt()).isEqualTo(deletedAt);
        assertThat(workflow.getStatus()).isEqualTo(WorkflowStatus.INACTIVE);
    }

    @Test
    void addAndRemoveTrigger_linkTriggerToWorkflow() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow,
                "trigger_1",
                WorkflowTriggerType.MANUAL,
                JsonNodeFactory.instance.objectNode());

        workflow.addTrigger(trigger);
        workflow.addTrigger(trigger);
        assertThat(workflow.getTriggers()).containsExactly(trigger);

        workflow.removeTrigger(trigger);
        assertThat(workflow.getTriggers()).isEmpty();
    }

    @Test
    void lifecycleCallbacks_populateUtcTimestamps() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);

        workflow.onCreate();

        assertThat(workflow.getCreatedAt()).isNotNull();
        assertThat(workflow.getUpdatedAt()).isNotNull();

        workflow.onUpdate();
        assertThat(workflow.getUpdatedAt()).isNotNull();
    }
}
