package com.trigrid.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ExpressionValidatorTest {

    private static final String NODE_ID = "log_1";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void validateConfig_acceptsKnownRootsNestedPathsIndexesAndEscapedLiterals() throws Exception {
        JsonNode config = objectMapper.readTree("""
                {
                  "message": "Hello {{ trigger.body.name }}!",
                  "nested": {
                    "items": [
                      "{{execution.id}}",
                      "{{now}}",
                      "{{now.timestamp}}",
                      "{{nodes.log_1.output.status}}",
                      "{{nodes.log_1.output.items[0].name}}",
                      "{{ nodes.log_1[0].output.results[2].value }}",
                      "{{trigger.items[0].nested[2].value}}",
                      "{{trigger.some-key.foo_bar}}",
                      "literal \\\\{{trigger.body.name}} stays escaped",
                      "escaped \\\\{{bad..path}} and real {{ trigger.body.id }}"
                    ],
                    "number": 42,
                    "flag": true,
                    "nothing": null
                  }
                }
                """);

        List<ValidationError> errors = validate("log_2", config);

        assertThat(errors).isEmpty();
    }

    @Test
    void validateConfig_acceptsTextualRootAndNullConfig() throws Exception {
        List<ValidationError> errors = new ArrayList<>();
        ExpressionValidator validator = validator();

        validator.validateConfig(NODE_ID, null, errors);
        validator.validateConfig(NODE_ID, objectMapper.getNodeFactory().textNode("{{trigger.body}}"), errors);
        validator.validateConfig(
                NODE_ID,
                objectMapper.getNodeFactory().textNode("single { and } braces are ignored"),
                errors);

        assertThat(errors).isEmpty();
    }

    @Test
    void validateConfig_collectsErrorsWhileTraversingObjectsAndArrays() throws Exception {
        JsonNode config = objectMapper.readTree("""
                {
                  "first": "{{unknown.path}}",
                  "array": [
                    "ok",
                    { "nested": "{{nodes.ghost.output}}" },
                    "{{trigger..body}}"
                  ]
                }
                """);

        List<ValidationError> errors = validate("email_2", config);

        assertThat(errors).hasSize(3);
        assertThat(errors).extracting(ValidationError::nodeId)
                .containsOnly("email_2");
        assertThat(errors).extracting(ValidationError::code)
                .containsOnly("INVALID_EXPRESSION");
        assertThat(errors).extracting(ValidationError::message).containsExactly(
                "Expression uses unsupported root 'unknown'",
                "Expression references unknown node 'ghost'",
                "Expression path contains invalid syntax");
    }

    @Test
    void validateConfig_reportsMissingClosingDelimiterAndStopsScanningThatString() throws Exception {
        assertSingleError(
                "{{trigger.body",
                "Malformed expression: missing closing '}}'");
        assertSingleError(
                "{{trigger.body}} then {{missing",
                "Malformed expression: missing closing '}}'");
    }

    @Test
    void validateConfig_reportsNestedOpeningDelimiter() throws Exception {
        assertSingleError(
                "{{trigger.{{body}}}}",
                "Malformed expression: nested '{{' is not allowed");
        assertSingleError(
                "{{{{trigger.body}}}}",
                "Malformed expression: nested '{{' is not allowed");
    }

    @Test
    void validateConfig_reportsEmptyExpressionPaths() throws Exception {
        assertSingleError("{{}}", "Expression path must not be empty");
        assertSingleError("{{   \t  }}", "Expression path must not be empty");
    }

    @Test
    void validateConfig_reportsInvalidPathSyntax() throws Exception {
        List<String> invalidPaths = List.of(
                "{{trigger..body}}",
                "{{trigger body}}",
                "{{trigger[abc]}}",
                "{{trigger.body[0}}",
                "{{.trigger}}",
                "{{trigger.body.}}",
                "{{trigger['body']}}",
                "{{T(java.lang.Runtime).getRuntime()}}",
                "{{trigger.body!}}",
                "{{trigger.body[0]extra}}");
        for (String expression : invalidPaths) {
            assertThat(validate(NODE_ID, objectMapper.getNodeFactory().textNode(expression)))
                    .as("expression=%s", expression)
                    .singleElement()
                    .satisfies(error -> {
                        assertThat(error.nodeId()).isEqualTo(NODE_ID);
                        assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
                        assertThat(error.message()).isEqualTo("Expression path contains invalid syntax");
                    });
        }
    }

    @Test
    void validateConfig_reportsUnsupportedRoots() throws Exception {
        assertSingleErrorMessage(
                "{{unknown.path}}",
                "Expression uses unsupported root 'unknown'");
        assertSingleErrorMessage(
                "{{ workflow.id }}",
                "Expression uses unsupported root 'workflow'");
        assertSingleErrorMessage(
                "{{NOW}}",
                "Expression uses unsupported root 'NOW'");
        assertSingleErrorMessage(
                "{{workflow[0].id}}",
                "Expression uses unsupported root 'workflow'");
    }

    @Test
    void validateConfig_requiresNodeSegmentAfterNodesRoot() throws Exception {
        assertSingleErrorMessage(
                "{{nodes}}",
                "Expression must reference a node after 'nodes'");
        assertSingleErrorMessage(
                "{{ nodes[0] }}",
                "Expression must reference a node after 'nodes'");
    }

    @Test
    void validateConfig_reportsUnknownNodeReference() throws Exception {
        assertSingleErrorMessage(
                "{{nodes.ghost.output}}",
                "Expression references unknown node 'ghost'");
        assertSingleErrorMessage(
                "{{ nodes.ghost[0].output }}",
                "Expression references unknown node 'ghost'");
    }

    @Test
    void validateConfig_reportsNodeReferenceThatIsNotUpstream() throws Exception {
        assertSingleErrorForNode(
                "log_1",
                "{{nodes.log_2.output}}",
                "Expression references node 'log_2', which is not upstream of this node");

        // A node cannot reference its own output; it is not its own ancestor.
        assertSingleErrorForNode(
                "log_1",
                "{{nodes.log_1.output}}",
                "Expression references node 'log_1', which is not upstream of this node");

        // Index syntax on the node ID still resolves the referenced node ID.
        assertSingleErrorForNode(
                "log_2",
                "{{nodes.log_2[0].output}}",
                "Expression references node 'log_2', which is not upstream of this node");
    }

    @Test
    void validateConfig_allowsIndexedNodeReferenceToUpstreamNode() throws Exception {
        List<ValidationError> errors = validate(
                "log_2", objectMapper.getNodeFactory().textNode("{{nodes.log_1[0].output.status}}"));

        assertThat(errors).isEmpty();
    }

    @Test
    void validateConfig_handlesNodeMissingFromAncestorMapAsHavingNoAncestors() throws Exception {
        ExpressionValidator validator = new ExpressionValidator(
                Set.of("trigger_1", "log_1", "orphan_1"),
                Map.of("log_1", Set.of("trigger_1")));

        List<ValidationError> errors = new ArrayList<>();
        validator.validateConfig(
                "orphan_1",
                objectMapper.getNodeFactory().textNode("{{nodes.trigger_1.output}}"),
                errors);

        assertThat(errors).singleElement().satisfies(error -> {
            assertThat(error.nodeId()).isEqualTo("orphan_1");
            assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
            assertThat(error.message()).contains("not upstream");
        });
    }

    @Test
    void validateConfig_ignoresPlainTextAndSingleBraces() throws Exception {
        List<ValidationError> errors = validate(
                NODE_ID, objectMapper.getNodeFactory().textNode("plain }} {{not closed? no; just text {"));

        // A lone "{{" without a closing "}}" is still a malformed expression.
        assertThat(errors).singleElement().satisfies(error -> {
            assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
            assertThat(error.message()).isEqualTo("Malformed expression: missing closing '}}'");
        });

        assertThat(validate(
                        NODE_ID,
                        objectMapper.getNodeFactory().textNode("plain text with single { and } braces")))
                .isEmpty();
    }

    private void assertSingleError(String text, String expectedMessage) throws Exception {
        assertSingleErrorMessage(text, expectedMessage);
    }

    private void assertSingleErrorMessage(String text, String expectedMessage) throws Exception {
        assertThat(validate(NODE_ID, objectMapper.getNodeFactory().textNode(text)))
                .as("expression=%s", text)
                .singleElement()
                .satisfies(error -> {
                    assertThat(error.nodeId()).isEqualTo(NODE_ID);
                    assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
                    assertThat(error.message()).isEqualTo(expectedMessage);
                });
    }

    private void assertSingleErrorForNode(String nodeId, String text, String expectedMessage)
            throws Exception {
        assertThat(validate(nodeId, objectMapper.getNodeFactory().textNode(text)))
                .as("nodeId=%s expression=%s", nodeId, text)
                .singleElement()
                .satisfies(error -> {
                    assertThat(error.nodeId()).isEqualTo(nodeId);
                    assertThat(error.code()).isEqualTo("INVALID_EXPRESSION");
                    assertThat(error.message()).isEqualTo(expectedMessage);
                });
    }

    private List<ValidationError> validate(String nodeId, JsonNode config) {
        List<ValidationError> errors = new ArrayList<>();
        validator().validateConfig(nodeId, config, errors);
        return errors;
    }

    private ExpressionValidator validator() {
        Map<String, Set<String>> ancestorsByNode = new HashMap<>();
        ancestorsByNode.put("trigger_1", Set.of());
        ancestorsByNode.put("log_1", Set.of("trigger_1"));
        ancestorsByNode.put("log_2", Set.of("trigger_1", "log_1"));
        ancestorsByNode.put("email_2", Set.of("trigger_1", "log_1", "log_2"));
        return new ExpressionValidator(
                Set.of("trigger_1", "log_1", "log_2", "email_2"), ancestorsByNode);
    }
}
