package com.trigrid.engine.expression;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import com.trigrid.config.ExecutionProperties;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Path-only {@code {{ path}}} expression resolver per 06_WORKFLOW_ENGINE.md §4.
 *
 * <p>Only lookups rooted at {@code trigger}, {@code nodes}, {@code execution},
 * or {@code now} are permitted. Values are never evaluated as code, and resolved
 * strings are never re-expanded. A whole-value expression preserves its JSON
 * type; embedded expressions are interpolated into a string. Missing paths
 * resolve to JSON null (or empty text when embedded) unless strict mode is
 * enabled, in which case resolution fails with {@code EXPRESSION_UNRESOLVED}.</p>
 */
@Component
public class PathExpressionResolver implements ExpressionResolver {

    public static final String EXPRESSION_UNRESOLVED = "EXPRESSION_UNRESOLVED";
    public static final String EXPRESSION_INVALID = "EXPRESSION_INVALID";

    private static final Set<String> ALLOWED_ROOTS = Set.of("trigger", "nodes", "execution", "now", "variables", "loop");
    private static final Pattern SIMPLE_NAME = Pattern.compile("[A-Za-z0-9_-]+");
    private static final Pattern INDEX_GROUP = Pattern.compile("\\[(\\d+)\\]");

    private final ObjectMapper objectMapper;
    private final boolean strictByDefault;

    public PathExpressionResolver(ObjectMapper objectMapper, ExecutionProperties properties) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.strictByDefault = properties != null && properties.strictExpressions();
    }

    @Override
    public JsonNode resolve(JsonNode config, Map<String, Object> context) {
        return resolve(config, context, strictByDefault);
    }

    public JsonNode resolve(JsonNode config, Map<String, Object> context, boolean strict) {
        JsonNode contextRoot = contextRoot(context);
        return resolveNode(config, contextRoot, strict);
    }

    /** Resolves a single template string (used by condition evaluation). */
    public JsonNode resolveTemplate(String template, Map<String, Object> context) {
        return resolveTemplate(template, contextRoot(context), strictByDefault);
    }

    private JsonNode resolveNode(JsonNode node, JsonNode contextRoot, boolean strict) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return node;
        }
        if (node.isObject()) {
            ObjectNode result = JsonNodeFactory.instance.objectNode();
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                result.set(field.getKey(), resolveNode(field.getValue(), contextRoot, strict));
            }
            return result;
        }
        if (node.isArray()) {
            ArrayNode result = JsonNodeFactory.instance.arrayNode();
            for (JsonNode item : node) {
                result.add(resolveNode(item, contextRoot, strict));
            }
            return result;
        }
        if (node.isTextual()) {
            return resolveTemplate(node.asText(), contextRoot, strict);
        }
        return node.deepCopy();
    }

    private JsonNode resolveTemplate(String template, JsonNode contextRoot, boolean strict) {
        if (template == null
                || (!containsExpressionStart(template) && !template.contains("\\{{"))) {
            return TextNode.valueOf(template == null ? "" : template);
        }
        List<TemplateToken> tokens = tokenize(template);
        if (tokens.size() == 1 && tokens.get(0).expression()) {
            Lookup lookup = lookup(tokens.get(0).value(), contextRoot);
            if (!lookup.found()) {
                if (strict) {
                    throw unresolved(tokens.get(0).value());
                }
                return NullNode.instance;
            }
            return lookup.value() == null ? NullNode.instance : lookup.value().deepCopy();
        }
        StringBuilder output = new StringBuilder();
        for (TemplateToken token : tokens) {
            if (!token.expression()) {
                output.append(token.value());
                continue;
            }
            Lookup lookup = lookup(token.value(), contextRoot);
            if (!lookup.found()) {
                if (strict) {
                    throw unresolved(token.value());
                }
                continue;
            }
            output.append(stringify(lookup.value()));
        }
        return TextNode.valueOf(output.toString());
    }

    private static boolean containsExpressionStart(String template) {
        for (int i = 0; i < template.length(); i++) {
            if (template.charAt(i) == '\\'
                    && template.startsWith("\\{{", i)) {
                i += 2;
                continue;
            }
            if (template.startsWith("{{", i)) {
                return true;
            }
        }
        return false;
    }

    private List<TemplateToken> tokenize(String template) {
        List<TemplateToken> tokens = new ArrayList<>();
        StringBuilder literal = new StringBuilder();
        int index = 0;
        int length = template.length();
        while (index < length) {
            if (template.startsWith("\\{{", index)) {
                literal.append("{{");
                index += 3;
                continue;
            }
            if (template.startsWith("{{", index)) {
                int close = template.indexOf("}}", index + 2);
                if (close < 0) {
                    throw new ExpressionResolutionException(
                            EXPRESSION_INVALID, "Unclosed expression in template.");
                }
                if (!literal.isEmpty()) {
                    tokens.add(new TemplateToken(literal.toString(), false));
                    literal.setLength(0);
                }
                String expression = template.substring(index + 2, close).trim();
                if (expression.isEmpty()) {
                    throw new ExpressionResolutionException(EXPRESSION_INVALID, "Expression path is empty.");
                }
                tokens.add(new TemplateToken(expression, true));
                index = close + 2;
                continue;
            }
            literal.append(template.charAt(index));
            index++;
        }
        if (!literal.isEmpty()) {
            tokens.add(new TemplateToken(literal.toString(), false));
        }
        return tokens;
    }

    private Lookup lookup(String expression, JsonNode contextRoot) {
        List<PathPart> parts = parsePath(expression);
        JsonNode current = contextRoot;
        for (PathPart part : parts) {
            if (current == null || !current.isObject() || !current.has(part.name())) {
                return Lookup.missing();
            }
            current = current.get(part.name());
            for (int arrayIndex : part.indices()) {
                if (current == null || !current.isArray() || arrayIndex < 0 || arrayIndex >= current.size()) {
                    return Lookup.missing();
                }
                current = current.get(arrayIndex);
            }
        }
        return Lookup.found(current == null ? NullNode.instance : current);
    }

    private List<PathPart> parsePath(String expression) {
        String[] rawSegments = expression.split("\\.", -1);
        if (rawSegments.length == 0) {
            throw new ExpressionResolutionException(EXPRESSION_INVALID, "Expression path is empty.");
        }
        List<PathPart> parts = new ArrayList<>(rawSegments.length);
        for (String raw : rawSegments) {
            int bracket = raw.indexOf('[');
            String name = bracket < 0 ? raw : raw.substring(0, bracket);
            if (name.isEmpty() || !SIMPLE_NAME.matcher(name).matches()) {
                throw new ExpressionResolutionException(
                        EXPRESSION_INVALID, "Expression path contains an invalid segment.");
            }
            List<Integer> indices = new ArrayList<>();
            if (bracket >= 0) {
                String suffix = raw.substring(bracket);
                Matcher matcher = INDEX_GROUP.matcher(suffix);
                int consumed = 0;
                while (matcher.find()) {
                    if (matcher.start() != consumed) {
                        throw invalidPath();
                    }
                    try {
                        indices.add(Integer.parseInt(matcher.group(1)));
                    } catch (NumberFormatException ex) {
                        throw invalidPath();
                    }
                    consumed = matcher.end();
                }
                if (consumed != suffix.length()) {
                    throw invalidPath();
                }
            }
            parts.add(new PathPart(name, indices));
        }
        if (!ALLOWED_ROOTS.contains(parts.get(0).name()) || !parts.get(0).indices().isEmpty()) {
            throw new ExpressionResolutionException(
                    EXPRESSION_INVALID, "Expression root is not allowed.");
        }
        return parts;
    }

    private JsonNode contextRoot(Map<String, Object> context) {
        if (context == null || context.isEmpty()) {
            return JsonNodeFactory.instance.objectNode();
        }
        JsonNode root = objectMapper.valueToTree(context);
        return root == null || root.isNull() ? JsonNodeFactory.instance.objectNode() : root;
    }

    private static String stringify(JsonNode value) {
        if (value == null || value.isNull() || value.isMissingNode()) {
            return "";
        }
        if (value.isTextual()) {
            return value.asText();
        }
        if (value.isValueNode()) {
            return value.asText();
        }
        return value.toString();
    }

    private static ExpressionResolutionException unresolved(String path) {
        return new ExpressionResolutionException(
                EXPRESSION_UNRESOLVED, "Expression path could not be resolved: " + path);
    }

    private static ExpressionResolutionException invalidPath() {
        return new ExpressionResolutionException(
                EXPRESSION_INVALID, "Expression path syntax is invalid.");
    }

    private record TemplateToken(String value, boolean expression) {}

    private record PathPart(String name, List<Integer> indices) {}

    private record Lookup(boolean found, JsonNode value) {
        static Lookup found(JsonNode value) {
            return new Lookup(true, value);
        }

        static Lookup missing() {
            return new Lookup(false, NullNode.instance);
        }
    }
}
