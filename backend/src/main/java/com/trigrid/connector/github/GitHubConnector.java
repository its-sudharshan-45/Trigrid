package com.trigrid.connector.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.connector.ApplicationConnector;
import com.trigrid.connector.ConnectorConfigSupport;
import com.trigrid.connector.ConnectorOperation;
import com.trigrid.connector.ProviderHttp;
import com.trigrid.oauth.OAuthProvider;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;

/** Phase 8: GitHub connector. Scope: repo (issues on accessible repositories). */
@Component
public class GitHubConnector implements ApplicationConnector {

    private static final String API = "https://api.github.com";

    private final ProviderHttp http;

    public GitHubConnector(ProviderHttp http) { this.http = http; }

    @Override public OAuthProvider provider() { return OAuthProvider.GITHUB; }
    @Override public String displayName() { return "GitHub"; }
    @Override public String description() { return "List repositories and issues; create issues and issue comments."; }
    @Override public String monogram() { return "GH"; }

    @Override
    public List<ConnectorOperation> operations() {
        return List.of(
            new ConnectorOperation("LIST_REPOSITORIES", "List repositories", "List repositories accessible to the connected account.", true, List.of()),
            new ConnectorOperation("LIST_ISSUES", "List issues", "List open issues for a repository (owner/repo).", true, List.of(
                field("repo", "Repository (owner/repo)", true, "e.g. octocat/hello-world"))),
            new ConnectorOperation("CREATE_ISSUE", "Create issue", "Create an issue in a repository.", false, List.of(
                field("repo", "Repository (owner/repo)", true, "e.g. octocat/hello-world"),
                field("title", "Title", true, ""),
                field("body", "Body", false, "Markdown body (supports {{...}})"),
                field("labels", "Labels", false, "Comma-separated, e.g. bug,needs-triage"))),
            new ConnectorOperation("CREATE_ISSUE_COMMENT", "Create issue comment", "Comment on an existing issue.", false, List.of(
                field("repo", "Repository (owner/repo)", true, "e.g. octocat/hello-world"),
                field("issueNumber", "Issue number", true, "Positive integer"),
                field("body", "Comment body", true, "Markdown comment (supports {{...}})"))));
    }

    private static ConnectorOperation.FieldDescriptor field(String n, String l, boolean req, String hint) {
        return new ConnectorOperation.FieldDescriptor(n, l, "text", req, hint);
    }

    @Override
    public void validateOperation(String operationId, JsonNode config) {
        if (config != null && config.has("repo")) repoParts(config);
        if (operationId.equals("CREATE_ISSUE_COMMENT") && config != null && config.has("issueNumber")) {
            issueNumber(config);
        }
    }

    @Override
    public ConnectorResult execute(ConnectorContext ctx, JsonNode config) {
        String op = ConnectorConfigSupport.requireText(config, "operation");
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Authorization", "Bearer " + ctx.accessToken());
        headers.put("Accept", "application/vnd.github+json");
        headers.put("X-GitHub-Api-Version", "2022-11-28");
        headers.put("User-Agent", "Trigrid-GitHubConnector");
        return switch (op) {
            case "LIST_REPOSITORIES" -> {
                ProviderHttp.Call call = http.send("GET", API + "/user/repos?per_page=50&type=owner", headers, null);
                yield new ConnectorResult(wrapArray(call.body(), "repositories"), call.method(), call.url(), call.status());
            }
            case "LIST_ISSUES" -> {
                String[] parts = repoParts(config);
                String url = API + "/repos/" + seg(parts[0]) + "/" + seg(parts[1]) + "/issues?state=open&per_page=50";
                ProviderHttp.Call call = http.send("GET", url, headers, null);
                yield new ConnectorResult(wrapArray(call.body(), "issues"), call.method(), call.url(), call.status());
            }
            case "CREATE_ISSUE" -> {
                String[] parts = repoPartsId(config);
                ObjectNode body = http.objectMapper().createObjectNode();
                body.put("title", ConnectorConfigSupport.requireText(config, "title"));
                String issueBody = ConnectorConfigSupport.optionalText(config, "body", "");
                if (!issueBody.isBlank()) body.put("body", issueBody);
                List<String> labels = ConnectorConfigSupport.stringList(config.get("labels"));
                if (!labels.isEmpty()) {
                    ArrayNode arr = body.putArray("labels");
                    labels.forEach(arr::add);
                }
                String url = API + "/repos/" + seg(parts[0]) + "/" + seg(parts[1]) + "/issues";
                ProviderHttp.Call call = http.send("POST", url, headers, body);
                yield new ConnectorResult(outputOf(call.body()), call.method(), call.url(), call.status());
            }
            case "CREATE_ISSUE_COMMENT" -> {
                String[] parts = repoPartsId(config);
                ObjectNode body = http.objectMapper().createObjectNode();
                body.put("body", ConnectorConfigSupport.requireText(config, "body"));
                String url = API + "/repos/" + seg(parts[0]) + "/" + seg(parts[1])
                        + "/issues/" + issueNumber(config) + "/comments";
                ProviderHttp.Call call = http.send("POST", url, headers, body);
                yield new ConnectorResult(outputOf(call.body()), call.method(), call.url(), call.status());
            }
            default -> throw new NonRetryableActionException("INVALID_NODE_CONFIG",
                    "'operation' is not supported by GitHub connector.");
        };
    }

    private String[] repoPartsId(JsonNode config) { return repoParts(config); }

    private String[] repoParts(JsonNode config) {
        String repo = ConnectorConfigSupport.requireText(config, "repo");
        String[] parts = repo.split("/", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()
                || parts[0].contains(" ") || parts[1].contains(" ")) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG",
                    "'repo' must be in owner/repo form.");
        }
        return parts;
    }

    private long issueNumber(JsonNode config) {
        JsonNode v = config.get("issueNumber");
        if (v == null) throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'issueNumber' is required.");
        if (v.isNumber()) {
            long n = v.asLong();
            if (n <= 0) throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'issueNumber' must be positive.");
            return n;
        }
        if (v.isTextual()) {
            try {
                long n = Long.parseLong(v.asText().trim());
                if (n <= 0) throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'issueNumber' must be positive.");
                return n;
            } catch (NumberFormatException ex) {
                throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'issueNumber' must be a positive integer.");
            }
        }
        throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'issueNumber' must be a positive integer.");
    }

    private Map<String, Object> wrapArray(JsonNode body, String key) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(key, http.objectMapper().convertValue(body, Object.class));
        if (body != null && body.isArray()) out.put("count", body.size());
        return out;
    }

    private Map<String, Object> outputOf(JsonNode body) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (body != null && body.isObject()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = http.objectMapper().convertValue(body, Map.class);
            out.putAll(m);
        }
        return out;
    }

    private static String seg(String v) { return UriUtils.encodePathSegment(v, StandardCharsets.UTF_8); }
}
