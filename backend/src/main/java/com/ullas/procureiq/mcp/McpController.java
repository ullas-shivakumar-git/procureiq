package com.ullas.procureiq.mcp;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ullas.procureiq.policy.EmbeddingException;
import com.ullas.procureiq.security.CurrentActor;
import com.ullas.procureiq.service.IncompleteIntakeException;
import com.ullas.procureiq.service.NotFoundException;
import com.ullas.procureiq.service.StaleVersionException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Minimal MCP server over the Streamable HTTP transport: one POST endpoint speaking JSON-RPC 2.0,
 * answering with plain application/json (no SSE stream, no server-initiated messages).
 *
 * <p>Tool failures (bad arguments, unknown id, incomplete request text) come back as a normal
 * result with isError=true, so the calling model sees the message and can retry. Protocol failures
 * (bad JSON, unknown method or tool) are JSON-RPC errors.
 */
@RestController
@Tag(name = "MCP")
public class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);

    static final String LATEST_PROTOCOL = "2025-06-18";
    static final Set<String> SUPPORTED_PROTOCOLS = Set.of("2025-06-18", "2025-03-26", "2024-11-05");

    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;

    private final McpTools tools;
    private final ObjectMapper mapper;

    public McpController(McpTools tools, ObjectMapper mapper) {
        this.tools = tools;
        this.mapper = mapper;
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "MCP JSON-RPC endpoint: initialize, ping, tools/list, tools/call")
    public ResponseEntity<Object> handle(@RequestBody String body) {
        JsonNode msg;
        try {
            msg = mapper.readTree(body);
        } catch (JsonProcessingException e) {
            return ResponseEntity.ok(error(null, PARSE_ERROR, "Parse error"));
        }
        if (msg == null || !msg.isObject() || !"2.0".equals(msg.path("jsonrpc").asText())
                || !msg.path("method").isTextual()) {
            return ResponseEntity.ok(error(msg != null ? msg.get("id") : null, INVALID_REQUEST, "Invalid Request"));
        }

        JsonNode id = msg.get("id");
        String method = msg.get("method").asText();
        JsonNode params = msg.path("params");

        // Notifications (no id) get no JSON-RPC response; the transport says 202 Accepted.
        if (id == null || id.isNull()) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }

        log.info("MCP {}{}", method, "tools/call".equals(method) ? " " + params.path("name").asText("?") + " " + params.path("arguments") : "");
        try {
            Object result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> Map.of();
                case "tools/list" -> Map.of("tools", tools.definitions());
                case "tools/call" -> callTool(params);
                default -> null;
            };
            if (result == null) {
                return ResponseEntity.ok(error(id, METHOD_NOT_FOUND, "Method not found: " + method));
            }
            return ResponseEntity.ok(success(id, result));
        } catch (McpTools.UnknownToolException e) {
            return ResponseEntity.ok(error(id, INVALID_PARAMS, e.getMessage()));
        } catch (RuntimeException e) {
            log.error("MCP {} failed", method, e);
            return ResponseEntity.ok(error(id, INTERNAL_ERROR, "Internal error"));
        }
    }

    @GetMapping("/mcp")
    public ResponseEntity<Void> noStream() {
        // This server doesn't offer a server-to-client SSE stream.
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    private Map<String, Object> initialize(JsonNode params) {
        String requested = params.path("protocolVersion").asText("");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", SUPPORTED_PROTOCOLS.contains(requested) ? requested : LATEST_PROTOCOL);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", Map.of("name", "procureiq", "version", "0.1.0"));
        result.put("instructions", "ProcureIQ turns plain-language purchase requests into policy-checked "
                + "purchase requests. Use create_purchase_request for new needs, get_request_status to follow up, "
                + "list_pending_approvals for approvers, and recommend_suppliers to compare suppliers and quotes."
                + (tools.hasPolicySearch() ? " Use search_policy before answering any policy or contract question." : ""));
        return result;
    }

    private Map<String, Object> callTool(JsonNode params) {
        String name = params.path("name").asText(null);
        if (name == null) {
            throw new McpTools.UnknownToolException("(missing name)");
        }
        JsonNode args = params.path("arguments");
        try {
            Object out = tools.call(name, args.isMissingNode() ? null : args, CurrentActor.get());
            return toolResult(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(out), false);
        } catch (McpTools.UnknownToolException e) {
            throw e;
        } catch (McpTools.ToolArgumentException | NotFoundException | IncompleteIntakeException
                 | StaleVersionException | IllegalStateException | IllegalArgumentException e) {
            return toolResult(e.getMessage(), true);
        } catch (EmbeddingException e) {
            log.warn("MCP {}: {}", name, e.getMessage());
            return toolResult("Policy search is unavailable right now: the embedding model did not answer. "
                    + "Try again later, and do not answer the policy question from memory.", true);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> toolResult(String text, boolean isError) {
        return Map.of("content", List.of(Map.of("type", "text", "text", text)), "isError", isError);
    }

    private static Map<String, Object> success(JsonNode id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> error(JsonNode id, int code, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", Map.of("code", code, "message", message));
        return m;
    }
}
