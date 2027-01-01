package com.trigrid.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.IntegrationTestBase;
import com.trigrid.auth.JwtService;
import com.trigrid.common.port.AuditRecorderPort;
import com.trigrid.common.security.AuditActionType;
import com.trigrid.common.security.AuditResourceType;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Phase 11 IT: audit recording, org isolation, RBAC, filters/pagination, redaction, immutability. */
class Phase11AuditIT extends IntegrationTestBase {

    private static final String AUTH = HttpHeaders.AUTHORIZATION;
    private static final String ORG_HEADER = "X-Organization-Id";

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JwtService jwtService;
    @Autowired private AuditRecorderPort auditRecorder;

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.execute("TRUNCATE TABLE trigrid.audit_logs, trigrid.organization_invitations, "
                + "trigrid.organization_members, trigrid.organizations, trigrid.workflow_triggers, "
                + "trigrid.workflow_versions, trigrid.workflows, trigrid.users CASCADE");
    }

    @Test
    void orgAndWorkflowLifecycle_eventsRecorded_feedReadableByOwnerAndAdmin() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");

        assertThat(countAudit(orgId, "ORGANIZATION_CREATED")).isEqualTo(1);

        mockMvc.perform(put("/api/organizations/{id}", orgId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "Acme Renamed", "description", "d"))))
                .andExpect(status().isOk());
        assertThat(countAudit(orgId, "ORGANIZATION_UPDATED")).isEqualTo(1);

        UUID admin = insertUser("admin@example.com");
        addMember(orgId, admin, "ADMIN");

        UUID workflowId = createWorkflow(auth, orgId, "Daily Report");
        assertThat(countAudit(orgId, "WORKFLOW_CREATED")).isEqualTo(1);
        UUID eventWorkflowId = jdbcTemplate.queryForObject(
                "SELECT resource_id FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = 'WORKFLOW_CREATED'",
                UUID.class, orgId);
        assertThat(eventWorkflowId).isEqualTo(workflowId);

        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(3))
                .andExpect(jsonPath("$.data[?(@.actionType=='ORGANIZATION_CREATED')].actorEmail")
                        .value("owner@example.com"))
                .andExpect(jsonPath("$.data[?(@.actionType=='WORKFLOW_CREATED')].resourceName")
                        .value("Daily Report"));

        // /activity alias serves the same feed.
        mockMvc.perform(get("/api/organizations/{id}/activity", orgId).header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(3));

        // ADMIN may view the audit log too.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId).header(AUTH, bearer(admin)))
                .andExpect(status().isOk());
    }

    @Test
    void failedOperation_noSuccessEventRecorded() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");

        mockMvc.perform(put("/api/organizations/{id}", orgId).header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", "", "description", "d"))))
                .andExpect(status().isBadRequest());

        assertThat(countAudit(orgId, "ORGANIZATION_UPDATED")).isZero();
        assertThat(countAudit(orgId, "ORGANIZATION_CREATED")).isEqualTo(1);
    }

    @Test
    void inviteAndRoleChange_eventsRecorded_tokenNeverPersistedInAudit() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");

        MvcResult invite = mockMvc.perform(post("/api/organizations/{id}/invitations", orgId)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("email", "new@example.com", "role", "EDITOR"))))
                .andExpect(status().isCreated()).andReturn();
        String token = parse(invite).path("data").path("token").asText();
        assertThat(token).isNotBlank();
        assertThat(countAudit(orgId, "MEMBER_INVITED")).isEqualTo(1);
        String inviteMetadata = jdbcTemplate.queryForObject(
                "SELECT metadata::text FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = 'MEMBER_INVITED'",
                String.class, orgId);
        assertThat(inviteMetadata).doesNotContain(token);

        UUID member = insertUser("member@example.com");
        addMember(orgId, member, "EDITOR");
        mockMvc.perform(put("/api/organizations/{id}/members/{userId}/role", orgId, member)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("role", "VIEWER"))))
                .andExpect(status().isOk());
        assertThat(countAudit(orgId, "MEMBER_ROLE_CHANGED")).isEqualTo(1);
        String roleMetadata = jdbcTemplate.queryForObject(
                "SELECT metadata::text FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = 'MEMBER_ROLE_CHANGED'",
                String.class, orgId);
        assertThat(roleMetadata).contains("EDITOR").contains("VIEWER");
    }

    @Test
    void editorAndViewer_denied403_denialRecorded_nonMemberHidden404() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");
        UUID editor = insertUser("editor@example.com");
        UUID viewer = insertUser("viewer@example.com");
        addMember(orgId, editor, "EDITOR");
        addMember(orgId, viewer, "VIEWER");

        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId).header(AUTH, bearer(editor)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("ACCESS_DENIED"));
        mockMvc.perform(get("/api/organizations/{id}/audit-logs/{eventId}", orgId, UUID.randomUUID())
                        .header(AUTH, bearer(viewer)))
                .andExpect(status().isForbidden());

        Long denials = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = 'ACCESS_DENIED' "
                        + "AND metadata->>'permission' = 'VIEW_AUDIT_LOG'",
                Long.class, orgId);
        assertThat(denials).isGreaterThanOrEqualTo(2);

        UUID stranger = insertUser("stranger@example.com");
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId).header(AUTH, bearer(stranger)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("ORGANIZATION_NOT_FOUND"));
        assertThat(countAudit(orgId, "AUTHORIZATION_FAILURE")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void crossOrganizationAccess_hidden() throws Exception {
        UUID ownerA = insertUser("a@example.com");
        UUID ownerB = insertUser("b@example.com");
        UUID orgA = createOrganization(bearer(ownerA), "Org A");
        UUID orgB = createOrganization(bearer(ownerB), "Org B");
        UUID eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.audit_logs WHERE organization_id = ? ORDER BY created_at DESC LIMIT 1",
                UUID.class, orgA);

        // Member of B, not of A: list and detail both hidden behind 404.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgA).header(AUTH, bearer(ownerB)))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/organizations/{id}/audit-logs/{eventId}", orgA, eventId)
                        .header(AUTH, bearer(ownerB)))
                .andExpect(status().isNotFound());

        // Member of B asking for A's event under B's path: event does not exist there.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs/{eventId}", orgB, eventId)
                        .header(AUTH, bearer(ownerB)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("AUDIT_EVENT_NOT_FOUND"));
    }

    @Test
    void filtersAndPagination_compose() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");
        for (String name : new String[] {"Second", "Third"}) {
            mockMvc.perform(put("/api/organizations/{id}", orgId).header(AUTH, auth)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json(Map.of("name", name, "description", "d"))))
                    .andExpect(status().isOk());
        }
        createWorkflow(auth, orgId, "Flow");

        // Action-type filter + pagination: 2 updates, page size 1.
        MvcResult page0 = mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("actionType", "ORGANIZATION_UPDATED")
                        .queryParam("page", "0").queryParam("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(2))
                .andExpect(jsonPath("$.data.length()").value(1)).andReturn();
        assertThat(parse(page0).path("pagination").path("totalPages").asInt()).isEqualTo(2);

        // Actor filter: owner authored everything; a random actor authored nothing.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("actorId", owner.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(4));
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("actorId", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(0));

        // Resource-type filter.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("resourceType", "WORKFLOW"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(1))
                .andExpect(jsonPath("$.data[0].actionType").value("WORKFLOW_CREATED"));

        // Date range: future window is empty; inverted range is rejected.
        String future = Instant.now().plusSeconds(3600).toString();
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("from", future))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pagination.totalElements").value(0));
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("from", future).queryParam("to", Instant.now().toString()))
                .andExpect(status().isBadRequest());

        // Ascending sort: oldest (org created) first.
        mockMvc.perform(get("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).queryParam("sort", "createdAt,asc"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].actionType").value("ORGANIZATION_CREATED"));
    }

    @Test
    void sensitiveMetadata_maskedBeforePersistAndRead() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");

        auditRecorder.record(AuditRecorderPort.AuditEventCommand.of(
                        owner, orgId, AuditActionType.ORGANIZATION_UPDATED,
                        AuditResourceType.ORGANIZATION, orgId, "Acme")
                .withMetadata(Map.of(
                        "password", "do-not-store-me-1",
                        "authorization", "Bearer do-not-store-me-2",
                        "note", "visible-note")));

        UUID eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = 'ORGANIZATION_UPDATED' "
                        + "ORDER BY created_at DESC LIMIT 1",
                UUID.class, orgId);
        MvcResult detail = mockMvc.perform(get("/api/organizations/{id}/audit-logs/{eventId}", orgId, eventId)
                        .header(AUTH, auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.metadata.password").value("***"))
                .andExpect(jsonPath("$.data.metadata.authorization").value("***"))
                .andExpect(jsonPath("$.data.metadata.note").value("visible-note"))
                .andReturn();
        assertThat(detail.getResponse().getContentAsString())
                .doesNotContain("do-not-store-me-1").doesNotContain("do-not-store-me-2");
    }

    @Test
    void auditRecords_immutableViaApi() throws Exception {
        UUID owner = insertUser("owner@example.com");
        String auth = bearer(owner);
        UUID orgId = createOrganization(auth, "Acme");
        UUID eventId = jdbcTemplate.queryForObject(
                "SELECT id FROM trigrid.audit_logs WHERE organization_id = ? LIMIT 1", UUID.class, orgId);

        mockMvc.perform(put("/api/organizations/{id}/audit-logs/{eventId}", orgId, eventId)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(delete("/api/organizations/{id}/audit-logs/{eventId}", orgId, eventId)
                        .header(AUTH, auth))
                .andExpect(status().isMethodNotAllowed());
        mockMvc.perform(post("/api/organizations/{id}/audit-logs", orgId)
                        .header(AUTH, auth).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isMethodNotAllowed());
        assertThat(countAudit(orgId, "ORGANIZATION_CREATED")).isEqualTo(1);
    }

    // --- helpers (mirrors Phase5ReliabilityIT) ---

    private long countAudit(UUID orgId, String action) {
        Long count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM trigrid.audit_logs WHERE organization_id = ? AND action_type = ?",
                Long.class, orgId, action);
        assertThat(count).isNotNull();
        return count;
    }

    private UUID createOrganization(String auth, String name) throws Exception {
        MvcResult r = mockMvc.perform(post("/api/organizations").header(AUTH, auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("name", name, "description", "test org"))))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(parse(r).path("data").path("id").asText());
    }

    private UUID createWorkflow(String auth, UUID orgId, String name) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("definition", logDefinition());
        MvcResult r = mockMvc.perform(post("/api/workflows").header(AUTH, auth).header(ORG_HEADER, orgId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().isCreated()).andReturn();
        return UUID.fromString(parse(r).path("data").path("id").asText());
    }

    private void addMember(UUID orgId, UUID userId, String role) {
        jdbcTemplate.update("INSERT INTO trigrid.organization_members (organization_id, user_id, role) VALUES (?, ?, ?)",
                orgId, userId, role);
    }

    private Map<String, Object> node(String id, String type, String label, Map<String, Object> config) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("id", id);
        n.put("position", Map.of("x", 10, "y", 10));
        n.put("data", Map.of("label", label, "config", config));
        n.put("type", type);
        return n;
    }

    private Map<String, Object> definition(List<Map<String, Object>> nodes, List<Map<String, Object>> edges) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("schemaVersion", 1);
        d.put("settings", Map.of("timeoutSeconds", 300));
        d.put("nodes", nodes);
        d.put("edges", edges);
        return d;
    }

    private Map<String, Object> logDefinition() {
        return definition(
                List.of(node("trig_1", "TRIGGER_MANUAL", "Manual", Map.of()),
                        node("log_1", "ACTION_LOG", "Log", Map.of("message", "hi", "level", "INFO"))),
                List.of(Map.of("id", "e1", "source", "trig_1", "target", "log_1")));
    }

    private UUID insertUser(String email) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("INSERT INTO trigrid.users (id, email, password_hash, full_name) VALUES (?, ?, ?, ?)",
                id, email, "test-only-hash", "Test User");
        return id;
    }

    private String bearer(UUID userId) {
        return "Bearer " + jwtService.issueAccessToken(userId, "USER");
    }

    private String json(Object v) throws Exception { return objectMapper.writeValueAsString(v); }

    private JsonNode parse(MvcResult r) throws Exception {
        return objectMapper.readTree(r.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
