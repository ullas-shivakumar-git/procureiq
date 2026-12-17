package com.ullas.procureiq.mcp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class McpControllerIT {

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    private ResultActions rpc(String body) throws Exception {
        return mvc.perform(post("/mcp").header("Authorization", AGENT).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM).content(body));
    }

    static final String AGENT = "Bearer demo-agent-token";

    @Test
    void initializeNegotiatesProtocolVersion() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-03-26\","
                + "\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1\"}}}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.result.protocolVersion").value("2025-03-26"))
                .andExpect(jsonPath("$.result.capabilities.tools").exists())
                .andExpect(jsonPath("$.result.serverInfo.name").value("procureiq"));

        rpc("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"1999-01-01\"}}")
                .andExpect(jsonPath("$.id").value("a"))
                .andExpect(jsonPath("$.result.protocolVersion").value(McpController.LATEST_PROTOCOL));
    }

    @Test
    void notificationIsAcceptedWithoutBody() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}").andExpect(status().isAccepted());
    }

    @Test
    void toolsListHasFourToolsWithSchemas() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}")
                .andExpect(jsonPath("$.result.tools", hasSize(4)))
                .andExpect(jsonPath("$.result.tools[*].name", containsInAnyOrder("create_purchase_request",
                        "get_request_status", "list_pending_approvals", "recommend_suppliers")))
                .andExpect(jsonPath("$.result.tools[0].inputSchema.type").value("object"));
    }

    @Test
    void createThenGetStatusThroughTools() throws Exception {
        String create = rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"create_purchase_request\","
                + "\"arguments\":{\"text\":\"Need 10 office chairs for Pune in 3 weeks at 12k each\",\"requester\":\"asha\"}}}")
                .andExpect(jsonPath("$.result.isError").value(false))
                .andExpect(jsonPath("$.result.content[0].type").value("text"))
                .andReturn().getResponse().getContentAsString();
        JsonNode payload = mapper.readTree(mapper.readTree(create).at("/result/content/0/text").asString());
        long id = payload.at("/request/id").asLong();
        assertThat(payload.at("/request/approvalLevel").asString()).isEqualTo("MANAGER");

        String status = rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"get_request_status\","
                + "\"arguments\":{\"id\":" + id + "}}}")
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode statusPayload = mapper.readTree(mapper.readTree(status).at("/result/content/0/text").asString());
        assertThat(statusPayload.at("/request/status").asString()).isEqualTo("PENDING_APPROVAL");
        assertThat(statusPayload.at("/request/requester").asString()).isEqualTo("asha");
        assertThat(statusPayload.at("/audit/0/actor").asString()).isEqualTo("claude for asha");

        rpc("{\"jsonrpc\":\"2.0\",\"id\":5,\"method\":\"tools/call\",\"params\":{\"name\":\"list_pending_approvals\",\"arguments\":{}}}")
                .andExpect(jsonPath("$.result.isError").value(false));
    }

    @Test
    void recommendSuppliersReturnsRankingAndQuotes() throws Exception {
        String out = rpc("{\"jsonrpc\":\"2.0\",\"id\":6,\"method\":\"tools/call\",\"params\":{\"name\":\"recommend_suppliers\","
                + "\"arguments\":{\"category\":\"FURNITURE\",\"quantity\":20}}}")
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode payload = mapper.readTree(mapper.readTree(out).at("/result/content/0/text").asString());
        assertThat(payload.get("ranked").size()).isEqualTo(2);
        assertThat(payload.at("/quotes/quantity").asInt()).isEqualTo(20);
    }

    @Test
    void toolErrorsAreResultsTheModelCanRead() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"get_request_status\",\"arguments\":{\"id\":424242}}}")
                .andExpect(jsonPath("$.result.isError").value(true));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/call\",\"params\":{\"name\":\"create_purchase_request\",\"arguments\":{\"requester\":\"asha\"}}}")
                .andExpect(jsonPath("$.result.isError").value(true))
                .andExpect(jsonPath("$.result.content[0].text").value("Missing required argument: text"));
    }

    @Test
    void protocolErrors() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"resources/list\"}")
                .andExpect(jsonPath("$.error.code").value(-32601));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":10,\"method\":\"tools/call\",\"params\":{\"name\":\"drop_tables\"}}")
                .andExpect(jsonPath("$.error.code").value(-32602));
        rpc("{not json").andExpect(jsonPath("$.error.code").value(-32700));
        rpc("{\"id\":11,\"method\":\"ping\"}").andExpect(jsonPath("$.error.code").value(-32600));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":12,\"method\":\"ping\"}").andExpect(jsonPath("$.result").isMap());
    }

    @Test
    void getIsNotAllowed() throws Exception {
        mvc.perform(get("/mcp").header("Authorization", AGENT)).andExpect(status().isMethodNotAllowed());
    }

    @Test
    void needsATokenAndAKnownOrigin() throws Exception {
        String ping = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}";
        mvc.perform(post("/mcp").contentType(MediaType.APPLICATION_JSON).content(ping))
                .andExpect(status().isUnauthorized());
        // A web page on another site must not drive the MCP server (DNS rebinding), even with a token.
        mvc.perform(post("/mcp").header("Authorization", AGENT).header("Origin", "https://evil.example")
                        .contentType(MediaType.APPLICATION_JSON).content(ping))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/forbidden-origin"));
        mvc.perform(post("/mcp").header("Authorization", AGENT).header("Origin", "http://localhost:5173")
                        .contentType(MediaType.APPLICATION_JSON).content(ping))
                .andExpect(status().isOk());
    }

    // ---- 2026-07-28 ------------------------------------------------------------------------------

    static final String V = McpController.MODERN_PROTOCOL;

    /** A 2026-07-28 request: version in params._meta, headers matching the body. */
    private ResultActions modern(String method, String name, String paramsJson) throws Exception {
        String meta = "\"_meta\":{\"io.modelcontextprotocol/protocolVersion\":\"" + V + "\"}";
        String params = paramsJson == null ? "{" + meta + "}" : "{" + meta + "," + paramsJson + "}";
        var req = post("/mcp").header("Authorization", AGENT).header("MCP-Protocol-Version", V)
                .header("Mcp-Method", method).contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}");
        if (name != null) {
            req = req.header("Mcp-Name", name);
        }
        return mvc.perform(req);
    }

    @Test
    void modernDiscoverReplacesInitialize() throws Exception {
        modern("server/discover", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").value("complete"))
                .andExpect(jsonPath("$.result.supportedVersions[0]").value(V))
                .andExpect(jsonPath("$.result.supportedVersions", hasItem("2025-06-18")))
                .andExpect(jsonPath("$.result.capabilities.tools").exists())
                .andExpect(jsonPath("$.result._meta['io.modelcontextprotocol/serverInfo'].name").value("procureiq"));
        // initialize and ping are gone in this revision: unknown method is HTTP 404 with -32601
        modern("initialize", null, null).andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value(-32601));
        modern("ping", null, null).andExpect(status().isNotFound());
    }

    @Test
    void modernToolsListCarriesResultTypeAndCachingHints() throws Exception {
        modern("tools/list", null, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").value("complete"))
                .andExpect(jsonPath("$.result.tools", hasSize(4)))
                .andExpect(jsonPath("$.result.ttlMs").value(300000))
                .andExpect(jsonPath("$.result.cacheScope").value("public"));
    }

    @Test
    void modernToolsCallNeedsAMatchingMcpNameHeader() throws Exception {
        String args = "\"name\":\"list_pending_approvals\",\"arguments\":{}";
        modern("tools/call", "list_pending_approvals", args)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.resultType").value("complete"))
                .andExpect(jsonPath("$.result.isError").value(false));
        modern("tools/call", null, args).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value(-32020));
        modern("tools/call", "recommend_suppliers", args).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value(-32020));
    }

    @Test
    void modernHeadersMustMatchTheBody() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":"
                + "{\"io.modelcontextprotocol/protocolVersion\":\"" + V + "\"}}}";
        // Mcp-Method says something else
        mvc.perform(post("/mcp").header("Authorization", AGENT).header("MCP-Protocol-Version", V)
                        .header("Mcp-Method", "tools/call").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value(-32020));
        // version header missing
        mvc.perform(post("/mcp").header("Authorization", AGENT).header("Mcp-Method", "tools/list")
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value(-32020));
    }

    @Test
    void unsupportedVersionListsTheSupportedOnes() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{\"_meta\":"
                + "{\"io.modelcontextprotocol/protocolVersion\":\"1900-01-01\"}}}";
        mvc.perform(post("/mcp").header("Authorization", AGENT).header("MCP-Protocol-Version", "1900-01-01")
                        .header("Mcp-Method", "tools/list").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32022))
                .andExpect(jsonPath("$.error.data.requested").value("1900-01-01"))
                .andExpect(jsonPath("$.error.data.supported[0]").value(V));
    }

    @Test
    void approvalIsNotATool() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}")
                .andExpect(jsonPath("$.result.tools[*].name", not(hasItem(containsString("approve")))));
    }
}
