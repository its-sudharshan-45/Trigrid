package com.trigrid.connector.google;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.trigrid.action.InvalidNodeConfigException;
import com.trigrid.action.NonRetryableActionException;
import com.trigrid.connector.ApplicationConnector;
import com.trigrid.connector.ConnectorConfigSupport;
import com.trigrid.connector.ConnectorOperation;
import com.trigrid.connector.ProviderHttp;
import com.trigrid.oauth.OAuthProvider;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriUtils;
import java.nio.charset.StandardCharsets;

/**
 * Phase 8: Google Sheets connector (Sheets API v4 + Drive file listing).
 * Requires scopes: spreadsheets, drive.readonly, openid, email.
 */
@Component
public class GoogleSheetsConnector implements ApplicationConnector {

    private static final String DRIVE_FILES =
            "https://www.googleapis.com/drive/v3/files?pageSize=20&fields=files(id,name,mimeType,modifiedTime)"
            + "&q=" + UriUtils.encodeQueryParam("mimeType = 'application/vnd.google-apps.spreadsheet'", StandardCharsets.UTF_8);
    private static final String SHEETS_BASE = "https://sheets.googleapis.com/v4/spreadsheets";

    private final ProviderHttp http;

    public GoogleSheetsConnector(ProviderHttp http) { this.http = http; }

    @Override public OAuthProvider provider() { return OAuthProvider.GOOGLE; }
    @Override public String displayName() { return "Google Sheets"; }
    @Override public String description() { return "Read, append, update, and create Google spreadsheets."; }
    @Override public String monogram() { return "GS"; }

    @Override
    public List<ConnectorOperation> operations() {
        return List.of(
            new ConnectorOperation("LIST_SPREADSHEETS", "List spreadsheets", "List accessible spreadsheets.", true, List.of()),
            new ConnectorOperation("READ_ROWS", "Read rows", "Read values from a range.", true, List.of(
                field("spreadsheetId", "Spreadsheet ID", true, "e.g. 1BxiMVs0XRA5nFMdKvBdBZjgmUUqptlbs74OgvE2upms"),
                field("range", "Range", false, "A1 range, default A1:Z1000"))),
            new ConnectorOperation("APPEND_ROWS", "Append rows", "Append rows to a spreadsheet.", false, List.of(
                field("spreadsheetId", "Spreadsheet ID", true, ""),
                field("range", "Range", false, "A1 range to append after, default A1"),
                field("values", "Values", true, "JSON array of arrays, e.g. [[\"a\",\"b\"]] or {{trigger.body.values}}"))),
            new ConnectorOperation("UPDATE_ROWS", "Update rows", "Overwrite a range of rows.", false, List.of(
                field("spreadsheetId", "Spreadsheet ID", true, ""),
                field("range", "Range", true, "A1 range to overwrite, e.g. A1:C1"),
                field("values", "Values", true, "JSON array of arrays"))),
            new ConnectorOperation("CREATE_SPREADSHEET", "Create spreadsheet", "Create a new spreadsheet.", false, List.of(
                field("title", "Title", true, "New spreadsheet title")))
        );
    }

    private static ConnectorOperation.FieldDescriptor field(String n, String l, boolean req, String hint) {
        return new ConnectorOperation.FieldDescriptor(n, l, "text", req, hint);
    }

    @Override
    public void validateOperation(String operationId, JsonNode config) {
        if (operationId.equals("APPEND_ROWS") || operationId.equals("UPDATE_ROWS")) {
            valuesNode(config); // throws InvalidNodeConfigException shape errors at save time when literal
        }
    }

    @Override
    public ConnectorResult execute(ConnectorContext ctx, JsonNode config) {
        String op = ConnectorConfigSupport.requireText(config, "operation");
        Map<String, String> headers = Map.of("Authorization", "Bearer " + ctx.accessToken());
        return switch (op) {
            case "LIST_SPREADSHEETS" -> {
                ProviderHttp.Call call = http.send("GET", DRIVE_FILES, headers, null);
                yield result(call, outputOf(call.body()));
            }
            case "READ_ROWS" -> {
                String id = ConnectorConfigSupport.requireText(config, "spreadsheetId");
                String range = ConnectorConfigSupport.optionalText(config, "range", "A1:Z1000");
                String url = SHEETS_BASE + "/" + seg(id) + "/values/" + seg(range);
                ProviderHttp.Call call = http.send("GET", url, headers, null);
                yield result(call, outputOf(call.body()));
            }
            case "APPEND_ROWS" -> {
                String id = ConnectorConfigSupport.requireText(config, "spreadsheetId");
                String range = ConnectorConfigSupport.optionalText(config, "range", "A1");
                String url = SHEETS_BASE + "/" + seg(id) + "/values/" + seg(range)
                        + ":append?valueInputOption=USER_ENTERED&insertDataOption=INSERT_ROWS";
                ObjectNode body = http.objectMapper().createObjectNode();
                body.set("values", valuesNode(config));
                ProviderHttp.Call call = http.send("POST", url, headers, body);
                yield result(call, outputOf(call.body()));
            }
            case "UPDATE_ROWS" -> {
                String id = ConnectorConfigSupport.requireText(config, "spreadsheetId");
                String range = ConnectorConfigSupport.requireText(config, "range");
                String url = SHEETS_BASE + "/" + seg(id) + "/values/" + seg(range) + "?valueInputOption=USER_ENTERED";
                ObjectNode body = http.objectMapper().createObjectNode();
                body.set("values", valuesNode(config));
                ProviderHttp.Call call = http.send("PUT", url, headers, body);
                yield result(call, outputOf(call.body()));
            }
            case "CREATE_SPREADSHEET" -> {
                String title = ConnectorConfigSupport.requireText(config, "title");
                ObjectNode body = http.objectMapper().createObjectNode();
                body.putObject("properties").put("title", title);
                ProviderHttp.Call call = http.send("POST", SHEETS_BASE, headers, body);
                Map<String, Object> out = outputOf(call.body());
                JsonNode props = call.body().path("properties");
                out.putIfAbsent("spreadsheetId", ProviderHttp.text(call.body(), "spreadsheetId"));
                out.putIfAbsent("title", ProviderHttp.text(props, "title"));
                yield result(call, out);
            }
            default -> throw new NonRetryableActionException("INVALID_NODE_CONFIG",
                    "'operation' is not supported by Google Sheets connector.");
        };
    }

    private ConnectorResult result(ProviderHttp.Call call, Map<String, Object> out) {
        return new ConnectorResult(out, call.method(), call.url(), call.status());
    }

    private JsonNode valuesNode(JsonNode config) {
        JsonNode v = config.get("values");
        if (v == null || v.isNull()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'values' is required.");
        }
        if (v.isTextual()) {
            // Raw template (save-time) or user-typed JSON: at runtime expressions
            // are already resolved to arrays; accept a JSON-array string here.
            String s = v.asText().trim();
            if (s.startsWith("[")) {
                try {
                    JsonNode parsed = http.objectMapper().readTree(s);
                    if (parsed.isArray()) return parsed;
                } catch (Exception ignored) {
                    // fall through
                }
            }
            if (s.contains("{{")) {
                // Unresolved template at validation time: shape-check later at runtime.
                throw new NonRetryableActionException("INVALID_NODE_CONFIG",
                        "'values' must be a JSON array of arrays.");
            }
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'values' must be a JSON array of arrays.");
        }
        if (!v.isArray()) {
            throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'values' must be a JSON array of arrays.");
        }
        for (JsonNode row : v) {
            if (!row.isArray()) {
                throw new NonRetryableActionException("INVALID_NODE_CONFIG", "'values' must be a JSON array of arrays.");
            }
        }
        return v;
    }

    private Map<String, Object> outputOf(JsonNode body) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (body == null) return out;
        if (body.isObject()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = http.objectMapper().convertValue(body, Map.class);
            out.putAll(m);
        } else {
            out.put("value", http.objectMapper().convertValue(body, Object.class));
        }
        return out;
    }

    private static String seg(String v) {
        return UriUtils.encodePathSegment(v, StandardCharsets.UTF_8);
    }
}
