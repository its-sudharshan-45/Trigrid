package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.IntegrationTestBase;
import com.trigrid.workflow.dto.WorkflowDefinition;
import com.trigrid.workflow.dto.WorkflowEdge;
import com.trigrid.workflow.dto.WorkflowNode;
import com.trigrid.workflow.dto.WorkflowNodeData;
import com.trigrid.workflow.dto.WorkflowPosition;
import com.trigrid.workflow.dto.WorkflowRetryPolicy;
import com.trigrid.workflow.dto.WorkflowSettings;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * Verifies PostgreSQL schema validation, JSONB/CHAR mappings, and owner-scoped
 * repository queries against the real Flyway schema.
 */
@Transactional
class WorkflowPersistenceIT extends IntegrationTestBase {

    @Autowired
    private WorkflowRepository workflowRepository;

    @Autowired
    private WorkflowVersionRepository workflowVersionRepository;

    @Autowired
    private WorkflowTriggerRepository workflowTriggerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private WorkflowDefinitionJsonMapper definitionJsonMapper;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute(
                "TRUNCATE TABLE trigrid.workflow_triggers, trigrid.workflow_versions, "
                        + "trigrid.workflows, trigrid.users CASCADE");
    }

    @Test
    void workflowQueries_areOwnerScoped_andExcludeSoftDeletedRows() {
        UUID ownerId = saveUser("owner@example.com");
        UUID otherId = saveUser("other@example.com");
        Workflow workflow = saveWorkflow(ownerId, "Customer Onboarding");

        assertThat(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(workflow.getId(), ownerId))
                .isPresent();
        assertThat(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(workflow.getId(), otherId))
                .isEmpty();
        assertThat(workflowRepository.findByOwnerIdAndDeletedAtIsNull(ownerId, Pageable.unpaged()))
                .hasSize(1);
        assertThat(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(
                        ownerId, "customer onboarding"))
                .isTrue();
        assertThat(workflowRepository.existsByOwnerIdAndNameIgnoreCaseAndDeletedAtIsNull(
                        otherId, "customer onboarding"))
                .isFalse();

        workflow.softDelete(Instant.parse("2026-12-19T10:15:30Z"));
        workflowRepository.saveAndFlush(workflow);

        assertThat(workflowRepository.findByIdAndOwnerIdAndDeletedAtIsNull(workflow.getId(), ownerId))
                .isEmpty();
        assertThat(workflowRepository.countByOwnerIdAndStatusAndDeletedAtIsNull(
                        ownerId, WorkflowStatus.INACTIVE))
                .isZero();
    }

    @Test
    void workflowVersionQueries_enforceWorkflowOwnership_andRoundTripJsonb() throws Exception {
        UUID ownerId = saveUser("owner@example.com");
        UUID otherId = saveUser("other@example.com");
        Workflow workflow = new Workflow(ownerId, "Customer Onboarding", null);
        ObjectNode firstDefinition = objectMapper.createObjectNode();
        firstDefinition.put("schemaVersion", 1);
        firstDefinition.putArray("nodes").addObject().put("id", "trigger_1");
        WorkflowVersion first = new WorkflowVersion(
                workflow, 1, firstDefinition, "initial", ownerId);
        WorkflowVersion second = new WorkflowVersion(
                workflow, 2, objectMapper.createObjectNode().put("schemaVersion", 1), "update", ownerId);
        workflow.addVersion(first);
        workflow.addVersion(second);
        workflowRepository.saveAndFlush(workflow);
        workflowVersionRepository.flush();

        WorkflowVersion loaded = workflowVersionRepository
                .findByIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(first.getId(), ownerId)
                .orElseThrow();
        assertThat(loaded.getDefinition()).isEqualTo(firstDefinition);
        assertThat(loaded.getSchemaVersion()).isEqualTo(1);
        assertThat(loaded.getCreatedBy()).isEqualTo(ownerId);
        assertThat(workflowVersionRepository
                        .findByIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(first.getId(), otherId))
                .isEmpty();
        assertThat(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                workflow.getId(), 2, ownerId))
                .isPresent();
        assertThat(workflowVersionRepository
                        .findByWorkflowIdAndVersionNumberAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                workflow.getId(), 2, otherId))
                .isEmpty();
        assertThat(workflowVersionRepository
                        .findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNullOrderByVersionNumberDesc(
                                workflow.getId(), ownerId))
                .extracting(WorkflowVersion::getVersionNumber)
                .containsExactly(2, 1);
        assertThat(workflowVersionRepository.findMaxVersionNumber(workflow.getId(), ownerId))
                .isEqualTo(2);
        assertThat(workflowVersionRepository.findMaxVersionNumber(workflow.getId(), otherId))
                .isZero();
    }

    @Test
    void workflowVersionDefinition_roundTripsTypedDtoThroughJsonb() throws Exception {
        UUID ownerId = saveUser("owner@example.com");
        Workflow workflow = new Workflow(ownerId, "Customer Onboarding", null);
        ObjectNode logConfig = objectMapper.createObjectNode()
                .put("message", "Hello {{trigger.body.name}}")
                .put("level", "INFO");
        WorkflowDefinition definition = new WorkflowDefinition(
                WorkflowDefinition.CURRENT_SCHEMA_VERSION,
                new WorkflowSettings(
                        300,
                        new WorkflowRetryPolicy(3, 5000L, 2.0, 60000L, 0.1)),
                List.of(
                        new WorkflowNode(
                                "trigger_1",
                                "TRIGGER_WEBHOOK",
                                new WorkflowPosition(80.0, 120.0),
                                new WorkflowNodeData("New customer", null, null)),
                        new WorkflowNode(
                                "log_1",
                                "ACTION_LOG",
                                new WorkflowPosition(320.5, 240.25),
                                new WorkflowNodeData(
                                        "Log greeting",
                                        logConfig,
                                        new WorkflowRetryPolicy(2, null, null, null, null)))),
                List.of(new WorkflowEdge("e1", "trigger_1", "log_1", null)));
        WorkflowVersion version = new WorkflowVersion(
                workflow,
                1,
                definitionJsonMapper.toJson(definition),
                "initial",
                ownerId);
        workflow.addVersion(version);
        workflowRepository.saveAndFlush(workflow);
        workflowVersionRepository.flush();

        String storedDefinition = jdbcTemplate.queryForObject(
                "SELECT definition::text FROM trigrid.workflow_versions WHERE id = ?",
                String.class,
                version.getId());
        JsonNode storedJson = objectMapper.readTree(storedDefinition);

        assertThat(objectMapper.writeValueAsString(canonicalize(storedJson)))
                .isEqualTo(objectMapper.writeValueAsString(
                        canonicalize(definitionJsonMapper.toJson(definition))));

        WorkflowDefinition reloaded = definitionJsonMapper.fromJson(storedJson);
        assertThat(reloaded.settings()).isEqualTo(definition.settings());
        assertThat(reloaded.edges()).isEqualTo(definition.edges());
        assertThat(reloaded.nodes()).hasSize(2);
        assertThat(reloaded.nodes().get(0).type()).isEqualTo("TRIGGER_WEBHOOK");
        assertThat(reloaded.nodes().get(0).data().config().isObject()).isTrue();
        assertThat(reloaded.nodes().get(1).id()).isEqualTo("log_1");
        assertThat(reloaded.nodes().get(1).data().retry())
                .isEqualTo(new WorkflowRetryPolicy(2, null, null, null, null));
        assertThat(reloaded.nodes().get(1).data().config().path("message").asText())
                .isEqualTo("Hello {{trigger.body.name}}");
    }

    @Test
    void triggerQueries_areOwnerScoped_andWebhookLookupRequiresEnabledActiveWorkflow() {
        UUID ownerId = saveUser("owner@example.com");
        UUID otherId = saveUser("other@example.com");
        Workflow workflow = new Workflow(ownerId, "Customer Onboarding", null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, objectMapper.createObjectNode(), "initial", ownerId);
        workflow.addVersion(version);
        String tokenHash = "b".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow,
                "trigger_1",
                WorkflowTriggerType.WEBHOOK,
                objectMapper.createObjectNode().put("requireSignature", true));
        trigger.updateWebhookCredentials(tokenHash, "encrypted-secret");
        trigger.enable();
        workflow.addTrigger(trigger);
        workflowRepository.saveAndFlush(workflow);
        workflow.activate(version);
        workflowRepository.saveAndFlush(workflow);

        assertThat(workflowTriggerRepository
                        .findByIdAndWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                trigger.getId(), workflow.getId(), ownerId))
                .isPresent();
        assertThat(workflowTriggerRepository
                        .findByIdAndWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                trigger.getId(), workflow.getId(), otherId))
                .isEmpty();
        assertThat(workflowTriggerRepository
                        .findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                workflow.getId(), ownerId))
                .hasSize(1);
        assertThat(workflowTriggerRepository
                        .findActiveWebhookByTokenHash(tokenHash))
                .isPresent()
                .get()
                .extracting(WorkflowTrigger::getId)
                .isEqualTo(trigger.getId());
        assertThat(workflowTriggerRepository.findActiveWebhookByTokenHash(tokenHash).orElseThrow()
                        .getWebhookTokenHash())
                .isEqualTo(tokenHash);

        trigger.disable();
        workflowTriggerRepository.saveAndFlush(trigger);
        assertThat(workflowTriggerRepository.findActiveWebhookByTokenHash(tokenHash)).isEmpty();

        trigger.enable();
        workflow.deactivate();
        workflowTriggerRepository.saveAndFlush(trigger);
        workflowRepository.saveAndFlush(workflow);
        assertThat(workflowTriggerRepository.findActiveWebhookByTokenHash(tokenHash)).isEmpty();
    }

    @Test
    void triggerQueries_excludeTriggersOfSoftDeletedWorkflow() {
        UUID ownerId = saveUser("owner@example.com");
        Workflow workflow = new Workflow(ownerId, "Onboarding", null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, JsonNodeFactory.instance.objectNode(), null, ownerId);
        workflow.addVersion(version);
        String tokenHash = "c".repeat(64);
        WorkflowTrigger trigger = new WorkflowTrigger(
                workflow, "trigger_1", WorkflowTriggerType.WEBHOOK, JsonNodeFactory.instance.objectNode());
        trigger.updateWebhookCredentials(tokenHash, null);
        trigger.enable();
        workflow.addTrigger(trigger);
        workflowRepository.saveAndFlush(workflow);
        workflow.activate(version);
        workflowRepository.saveAndFlush(workflow);

        workflow.softDelete(Instant.parse("2026-12-19T10:15:30Z"));
        workflowRepository.saveAndFlush(workflow);

        assertThat(workflowTriggerRepository
                        .findByWorkflowIdAndWorkflowOwnerIdAndWorkflowDeletedAtIsNull(
                                workflow.getId(), ownerId))
                .isEqualTo(List.of());
        assertThat(workflowTriggerRepository.findActiveWebhookByTokenHash(tokenHash)).isEmpty();
    }

    private JsonNode canonicalize(JsonNode node) {
        if (node.isObject()) {
            ObjectNode sorted = JsonNodeFactory.instance.objectNode();
            List<String> fieldNames = new ArrayList<>();
            node.fieldNames().forEachRemaining(fieldNames::add);
            fieldNames.sort(String::compareTo);
            fieldNames.forEach(field -> sorted.set(field, canonicalize(node.get(field))));
            return sorted;
        }
        if (node.isArray()) {
            ArrayNode elements = JsonNodeFactory.instance.arrayNode();
            node.forEach(element -> elements.add(canonicalize(element)));
            return elements;
        }
        return node.deepCopy();
    }

    private UUID saveUser(String email) {
        UUID userId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                userId,
                email,
                "test-only-hash",
                "Test User");
        return userId;
    }

    private Workflow saveWorkflow(UUID ownerId, String name) {
        Workflow workflow = new Workflow(ownerId, name, null);
        WorkflowVersion version = new WorkflowVersion(
                workflow, 1, JsonNodeFactory.instance.objectNode(), null, ownerId);
        workflow.addVersion(version);
        return workflowRepository.saveAndFlush(workflow);
    }
}
