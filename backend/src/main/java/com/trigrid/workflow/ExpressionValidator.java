package com.trigrid.workflow;

import static com.trigrid.workflow.WorkflowValidationCodes.INVALID_EXPRESSION;

import com.fasterxml.jackson.databind.JsonNode;
import com.trigrid.workflow.WorkflowValidator.ValidationError;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates {@code {{ path }}} templates inside node config strings. Only path
 * lookups rooted at {@code trigger}, {@code nodes}, {@code execution}, or
 * {@code now} are accepted; node references must exist and be upstream.
 */
final class ExpressionValidator {

    private static final Set<String> ROOTS = Set.of("trigger", "nodes", "execution", "now", "variables", "loop");
    private static final Pattern PATH_PATTERN = Pattern.compile(
            "[A-Za-z0-9_-]+(?:\\[\\d+\\])*(?:\\.[A-Za-z0-9_-]+(?:\\[\\d+\\])*)*");
    private static final Pattern INDEX_SUFFIX = Pattern.compile("(?:\\[\\d+\\])+$");

    private final Set<String> nodeIds;
    private final Map<String, Set<String>> ancestorsByNode;

    ExpressionValidator(Set<String> nodeIds, Map<String, Set<String>> ancestorsByNode) {
        this.nodeIds = nodeIds;
        this.ancestorsByNode = ancestorsByNode;
    }

    void validateConfig(String nodeId, JsonNode config, List<ValidationError> errors) {
        if (config == null) {
            return;
        }
        walk(nodeId, config, errors);
    }

    private void walk(String nodeId, JsonNode node, List<ValidationError> errors) {
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
            while (fields.hasNext()) {
                walk(nodeId, fields.next().getValue(), errors);
            }
        } else if (node.isArray()) {
            for (JsonNode child : node) {
                walk(nodeId, child, errors);
            }
        } else if (node.isTextual()) {
            validateString(nodeId, node.asText(), errors);
        }
    }

    private void validateString(String nodeId, String text, List<ValidationError> errors) {
        int index = 0;
        while (index < text.length()) {
            if (text.startsWith("\\{{", index)) {
                index += 3;
                continue;
            }
            if (text.startsWith("{{", index)) {
                int close = text.indexOf("}}", index + 2);
                if (close < 0) {
                    errors.add(error(nodeId, "Malformed expression: missing closing '}}'"));
                    return;
                }
                String content = text.substring(index + 2, close);
                if (content.contains("{{")) {
                    errors.add(error(nodeId, "Malformed expression: nested '{{' is not allowed"));
                } else {
                    validatePath(nodeId, content, errors);
                }
                index = close + 2;
                continue;
            }
            index++;
        }
    }

    private void validatePath(String nodeId, String content, List<ValidationError> errors) {
        String path = content.trim();
        if (path.isEmpty()) {
            errors.add(error(nodeId, "Expression path must not be empty"));
            return;
        }
        if (!PATH_PATTERN.matcher(path).matches()) {
            errors.add(error(nodeId, "Expression path contains invalid syntax"));
            return;
        }
        String[] segments = path.split("\\.");
        String root = baseName(segments[0]);
        if (!ROOTS.contains(root)) {
            errors.add(error(nodeId, "Expression uses unsupported root '" + root + "'"));
            return;
        }
        if (!"nodes".equals(root)) {
            return;
        }
        if (segments.length < 2) {
            errors.add(error(nodeId, "Expression must reference a node after 'nodes'"));
            return;
        }
        String referencedNodeId = baseName(segments[1]);
        if (!nodeIds.contains(referencedNodeId)) {
            errors.add(error(nodeId, "Expression references unknown node '" + referencedNodeId + "'"));
            return;
        }
        Set<String> ancestors = ancestorsByNode.getOrDefault(nodeId, Set.of());
        if (!ancestors.contains(referencedNodeId)) {
            errors.add(error(nodeId,
                    "Expression references node '" + referencedNodeId
                            + "', which is not upstream of this node"));
        }
    }

    private static String baseName(String segment) {
        return INDEX_SUFFIX.matcher(segment).replaceFirst("");
    }

    private static ValidationError error(String nodeId, String message) {
        return new ValidationError(nodeId, INVALID_EXPRESSION, message);
    }
}
