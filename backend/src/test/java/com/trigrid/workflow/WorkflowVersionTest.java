package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowVersionTest {

    private static final UUID OWNER_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID EDITOR_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void constructor_storesImmutableSnapshot_andDefaultsSchemaVersion() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ObjectNode definition = JsonNodeFactory.instance.objectNode();
        definition.put("schemaVersion", 1);

        WorkflowVersion version = new WorkflowVersion(workflow, 3, definition, "added email", EDITOR_ID);

        assertThat(version.getWorkflow()).isSameAs(workflow);
        assertThat(version.getVersionNumber()).isEqualTo(3);
        assertThat(version.getSchemaVersion()).isEqualTo(WorkflowVersion.CURRENT_SCHEMA_VERSION);
        assertThat(version.getChangeNote()).isEqualTo("added email");
        assertThat(version.getCreatedBy()).isEqualTo(EDITOR_ID);
        assertThat(version.getDefinition()).isEqualTo(definition);
    }

    @Test
    void constructor_copiesDefinition_soLaterMutationCannotChangeSnapshot() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        ObjectNode definition = JsonNodeFactory.instance.objectNode();
        definition.put("schemaVersion", 1);

        WorkflowVersion version = new WorkflowVersion(workflow, 1, definition, null, EDITOR_ID);
        definition.put("schemaVersion", 99);

        assertThat(version.getDefinition().path("schemaVersion").asInt()).isEqualTo(1);
    }

    @Test
    void constructor_rejectsInvalidVersionsAndMissingRequiredValues() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);

        assertThatThrownBy(() -> new WorkflowVersion(
                        workflow, 0, JsonNodeFactory.instance.objectNode(), null, EDITOR_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowVersion(
                        workflow, 1, JsonNodeFactory.instance.objectNode(), 0, null, EDITOR_ID))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WorkflowVersion(workflow, 1, null, null, EDITOR_ID))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new WorkflowVersion(
                        workflow, 1, JsonNodeFactory.instance.objectNode(), null, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void lifecycleCallback_populatesCreatedTimestamp() {
        Workflow workflow = new Workflow(OWNER_ID, "Onboarding", null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, JsonNodeFactory.instance.objectNode(), null, EDITOR_ID);

        version.onCreate();

        assertThat(version.getCreatedAt()).isNotNull();
    }
}
