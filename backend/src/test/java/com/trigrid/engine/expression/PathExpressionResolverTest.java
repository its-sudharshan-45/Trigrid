package com.trigrid.engine.expression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.trigrid.config.ExecutionProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PathExpressionResolverTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final PathExpressionResolver resolver = new PathExpressionResolver(
            objectMapper,
            new ExecutionProperties(null, null, null, null, null, null, false, null, null, null, null, null, null, null, null, null, null));

    private Map<String, Object> context() throws Exception {
        JsonNode trigger = objectMapper.readTree("""
                { "body": { "email": "ravi@example.com", "age": 42, "tags": ["a", "b"] } }
                """);
        JsonNode nodes = objectMapper.readTree("""
                { "http_1": { "output": { "status": 200 } } }
                """);
        return Map.of("trigger", trigger, "nodes", nodes, "now", "2026-12-07T09:30:01Z");
    }

    @Test
    void wholeValueExpressionPreservesType() throws Exception {
        JsonNode config = objectMapper.readTree("""
{ "age": "{{trigger.body.age}}" }
""");

        JsonNode resolved = resolver.resolve(config, context());

        assertThat(resolved.get("age").isNumber()).isTrue();
        assertThat(resolved.get("age").asInt()).isEqualTo(42);
    }

    @Test
    void embeddedExpressionInterpolatesToString() throws Exception {
        JsonNode config = objectMapper.readTree("""
{ "msg": "Hi {{trigger.body.email}}!" }
""");

        JsonNode resolved = resolver.resolve(config, context());

        assertThat(resolved.get("msg").asText()).isEqualTo("Hi ravi@example.com!");
    }

    @Test
    void resolvesNestedNodeOutputAndArrayIndex() throws Exception {
        JsonNode config = objectMapper.readTree("""
                { "status": "{{nodes.http_1.output.status}}", "first": "{{trigger.body.tags[0]}}" }
                """);

        JsonNode resolved = resolver.resolve(config, context());

        assertThat(resolved.get("status").asInt()).isEqualTo(200);
        assertThat(resolved.get("first").asText()).isEqualTo("a");
    }

    @Test
    void missingPathResolvesToNullNonStrictAndFailsStrict() throws Exception {
        JsonNode config = objectMapper.readTree("""
{ "x": "{{trigger.body.missing}}" }
""");

        JsonNode resolved = resolver.resolve(config, context());
        assertThat(resolved.get("x").isNull()).isTrue();

        assertThatThrownBy(() -> resolver.resolve(config, context(), true))
                .isInstanceOfSatisfying(ExpressionResolutionException.class,
                        ex -> org.assertj.core.api.Assertions.assertThat(ex.errorCode())
                                .isEqualTo("EXPRESSION_UNRESOLVED"));
    }

    @Test
    void rejectsUnknownRootsAndCodeLikeExpressions() throws Exception {
        JsonNode config = objectMapper.readTree("""
{ "x": "{{foo.bar}}" }
""");
        assertThatThrownBy(() -> resolver.resolve(config, context()))
                .isInstanceOf(ExpressionResolutionException.class);

        JsonNode evil = objectMapper.readTree(
                """
{ "x": "{{ T(java.lang.Runtime).getRuntime().exec('id') }}" }
""");
        assertThatThrownBy(() -> resolver.resolve(evil, context()))
                .isInstanceOf(ExpressionResolutionException.class);
    }

    @Test
    void escapedExpressionStaysLiteral() throws Exception {
        JsonNode config = objectMapper.createObjectNode()
                .put("x", "\\{{trigger.body.email}}");

        JsonNode resolved = resolver.resolve(config, context());

        assertThat(resolved.get("x").asText()).isEqualTo("{{trigger.body.email}}");
    }
}
