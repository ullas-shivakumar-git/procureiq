package com.ullas.procureiq.mcp;

import com.ullas.procureiq.policy.EmbeddingException;
import com.ullas.procureiq.security.CurrentActor;
import com.ullas.procureiq.service.IncompleteIntakeException;
import com.ullas.procureiq.service.NotFoundException;
import com.ullas.procureiq.service.StaleVersionException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * MCP server over the Streamable HTTP transport: one POST endpoint speaking JSON-RPC 2.0, answering
 * with plain application/json (no SSE stream, no server-initiated messages).
 *
 * <p>It serves two eras of the protocol on the same endpoint, chosen by how each request opens:
 * <ul>
 *   <li><b>2026-07-28 (stateless).</b> A request whose params._meta carries
 *       "io.modelcontextprotocol/protocolVersion". There is no initialize handshake and no ping;
 *       server/discover describes the server. The MCP-Protocol-Version, Mcp-Method and (for tools/call)
 *       Mcp-Name headers must match the body, so proxies and gateways can route on headers without
 *       parsing JSON. Every result carries resultType "complete", tools/list carries caching hints, and
 *       protocol errors use HTTP statuses: 400 for bad headers or versions, 404 for unknown methods.</li>
 *   <li><b>2025-06-18, 2025-03-26, 2024-11-05 (legacy).</b> initialize, ping, tools/list, tools/call,
 *       with JSON-RPC errors inside HTTP 200, exactly as before.</li>
 * </ul>
 *
 * <p>Tool failures (bad arguments, unknown id, incomplete request text) come back as a normal result
 * with isError=true in both eras, so the calling model sees the message and can retry.
 */
@RestController
@Tag(name = "MCP")
public class McpController {

    private static final Logger log = LoggerFactory.getLogger(McpController.class);

    static final String MODERN_PROTOCOL = "2026-07-28";
    static final String LATEST_PROTOCOL = "2025-06-18";
    static final Set<String> SUPPORTED_PROTOCOLS = Set.of("2025-06-18", "2025-03-26", "2024-11-05");
    /** Newest first, as server/discover and version errors list them. */
    static final List<String> ALL_VERSIONS = List.of(MODERN_PROTOCOL, "2025-06-18", "2025-03-26", "2024-11-05");

    static final String META_VERSION = "io.modelcontextprotocol/protocolVersion";
    static final String META_SERVER_INFO = "io.modelcontextprotocol/serverInfo";
    static final Map<String, Object> SERVER_INFO = Map.of("name", "procureiq", "version", "0.1.0");
    /** The tool list only changes on restart (policy search on or off) and holds nothing user-specific. */
    static final long TOOLS_TTL_MS = 300_000;

    private static final int PARSE_ERROR = -32700;
    private static final int INVALID_REQUEST = -32600;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INVALID_PARAMS = -32602;
    private static final int INTERNAL_ERROR = -32603;
    static final int HEADER_MISMATCH = -32020;
    static final int UNSUPPORTED_VERSION = -32022;

    private final McpTools tools;
    private final ObjectMapper mapper;

    public McpController(McpTools tools, ObjectMapper mapper) {
        this.tools = tools;
        this.mapper = mapper;
    }

    @PostMapping(value = "/mcp", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "MCP JSON-RPC endpoint: server/discover, tools/list, tools/call (2026-07-28), "
            + "and initialize, ping, tools/list, tools/call for older clients")
    public ResponseEntity<Object> handle(@RequestBody String body, @RequestHeader HttpHeaders headers) {
        JsonNode msg;
        try {
            msg = mapper.readTree(body);
        } catch (JacksonException e) {
            return ResponseEntity.ok(error(null, PARSE_ERROR, "Parse error", null));
        }
        if (msg == null || !msg.isObject() || !"2.0".equals(msg.path("jsonrpc").asString(""))
                || !msg.path("method").isString()) {
            return ResponseEntity.ok(error(msg != null ? msg.get("id") : null, INVALID_REQUEST, "Invalid Request", null));
        }

        JsonNode id = msg.get("id");
        String method = msg.get("method").asString();
        JsonNode params = msg.path("params");

        // Notifications (no id) get no JSON-RPC response; the transport says 202 Accepted.
        if (id == null || id.isNull()) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).build();
        }

        log.info("MCP {}{}", method, "tools/call".equals(method) ? " " + params.path("name").asString("?") + " " + params.path("arguments") : "");
        String metaVersion = params.path("_meta").path(META_VERSION).asString(null);
        String headerVersion = headers.getFirst("MCP-Protocol-Version");
        if (metaVersion != null) {
            return modern(id, method, params, metaVersion, headers);
        }
        if (MODERN_PROTOCOL.equals(headerVersion)) {
            return ResponseEntity.badRequest().body(error(id, INVALID_PARAMS,
                    "A " + MODERN_PROTOCOL + " request must carry params._meta[\"" + META_VERSION + "\"]", null));
        }
        return legacy(id, method, params);
    }

    // ---- 2026-07-28 ------------------------------------------------------------------------------

    private ResponseEntity<Object> modern(JsonNode id, String method, JsonNode params, String version, HttpHeaders headers) {
        // Headers must say the same as the body; a mismatch is the client's or a proxy's bug.
        String headerVersion = headers.getFirst("MCP-Protocol-Version");
        if (!version.equals(headerVersion)) {
            return headerMismatch(id, "MCP-Protocol-Version header (" + headerVersion + ") must equal params._meta version (" + version + ")");
        }
        if (!method.equals(headers.getFirst("Mcp-Method"))) {
            return headerMismatch(id, "Mcp-Method header must equal the method (" + method + ")");
        }
        if ("tools/call".equals(method)) {
            String name = params.path("name").asString(null);
            if (name == null || !name.equals(headers.getFirst("Mcp-Name"))) {
                return headerMismatch(id, "Mcp-Name header must equal params.name (" + name + ")");
            }
        }
        if (!MODERN_PROTOCOL.equals(version)) {
            Map<String, Object> data = Map.of("supported", ALL_VERSIONS, "requested", version);
            return ResponseEntity.badRequest().body(error(id, UNSUPPORTED_VERSION, "Unsupported protocol version", data));
        }

        try {
            Map<String, Object> result = switch (method) {
                case "server/discover" -> discover();
                case "tools/list" -> {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("tools", tools.definitions());
                    r.put("ttlMs", TOOLS_TTL_MS);
                    r.put("cacheScope", "public");
                    yield r;
                }
                case "tools/call" -> callTool(params);
                default -> null; // initialize and ping no longer exist in this revision
            };
            if (result == null) {
                return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error(id, METHOD_NOT_FOUND, "Method not found: " + method, null));
            }
            Map<String, Object> complete = new LinkedHashMap<>();
            complete.put("resultType", "complete");
            complete.putAll(result);
            complete.put("_meta", Map.of(META_SERVER_INFO, SERVER_INFO));
            return ResponseEntity.ok(success(id, complete));
        } catch (McpTools.UnknownToolException e) {
            return ResponseEntity.badRequest().body(error(id, INVALID_PARAMS, e.getMessage(), null));
        } catch (RuntimeException e) {
            log.error("MCP {} failed", method, e);
            return ResponseEntity.internalServerError().body(error(id, INTERNAL_ERROR, "Internal error", null));
        }
    }

    private Map<String, Object> discover() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("supportedVersions", ALL_VERSIONS);
        result.put("capabilities", Map.of("tools", Map.of()));
        result.put("instructions", instructions());
        result.put("ttlMs", TOOLS_TTL_MS);
        result.put("cacheScope", "public");
        return result;
    }

    private static ResponseEntity<Object> headerMismatch(JsonNode id, String message) {
        return ResponseEntity.badRequest().body(error(id, HEADER_MISMATCH, message, null));
    }

    // ---- 2025-06-18 and older --------------------------------------------------------------------

    private ResponseEntity<Object> legacy(JsonNode id, String method, JsonNode params) {
        try {
            Object result = switch (method) {
                case "initialize" -> initialize(params);
                case "ping" -> Map.of();
                case "tools/list" -> Map.of("tools", tools.definitions());
                case "tools/call" -> callTool(params);
                default -> null;
            };
            if (result == null) {
                return ResponseEntity.ok(error(id, METHOD_NOT_FOUND, "Method not found: " + method, null));
            }
            return ResponseEntity.ok(success(id, result));
        } catch (McpTools.UnknownToolException e) {
            return ResponseEntity.ok(error(id, INVALID_PARAMS, e.getMessage(), null));
        } catch (RuntimeException e) {
            log.error("MCP {} failed", method, e);
            return ResponseEntity.ok(error(id, INTERNAL_ERROR, "Internal error", null));
        }
    }

    private Map<String, Object> initialize(JsonNode params) {
        String requested = params.path("protocolVersion").asString("");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("protocolVersion", SUPPORTED_PROTOCOLS.contains(requested) ? requested : LATEST_PROTOCOL);
        result.put("capabilities", Map.of("tools", Map.of("listChanged", false)));
        result.put("serverInfo", SERVER_INFO);
        result.put("instructions", instructions());
        return result;
    }

    // ---- shared ----------------------------------------------------------------------------------

    @GetMapping("/mcp")
    public ResponseEntity<Void> noStream() {
        // This server doesn't offer a server-to-client SSE stream.
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    private String instructions() {
        return "ProcureIQ turns plain-language purchase requests into policy-checked "
                + "purchase requests. Use create_purchase_request for new needs, get_request_status to follow up, "
                + "list_pending_approvals for approvers, and recommend_suppliers to compare suppliers and quotes."
                + (tools.hasPolicySearch() ? " Use search_policy before answering any policy or contract question." : "");
    }

    private Map<String, Object> callTool(JsonNode params) {
        String name = params.path("name").asString(null);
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
        } catch (JacksonException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Object> toolResult(String text, boolean isError) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("content", List.of(Map.of("type", "text", "text", text)));
        m.put("isError", isError);
        return m;
    }

    private static Map<String, Object> success(JsonNode id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return m;
    }

    private static Map<String, Object> error(JsonNode id, int code, String message, Object data) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("message", message);
        if (data != null) {
            err.put("data", data);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", err);
        return m;
    }
}
