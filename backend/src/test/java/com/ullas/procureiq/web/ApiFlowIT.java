package com.ullas.procureiq.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ApiFlowIT {

    static final String LAPTOPS = "Need 25 laptops for new joiners in Bangalore in 4 weeks, budget around 20 lakh";

    // Demo tokens from application.yml
    static final String ASHA = "Bearer demo-asha-token";
    static final String PRIYA = "Bearer demo-priya-token";
    static final String RAVI = "Bearer demo-ravi-token";
    static final String BALA = "Bearer demo-bala-token";

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Test
    void previewCreateApproveIssuePoAudit() throws Exception {
        // preview: nothing saved
        mvc.perform(post("/api/intake/preview").header("Authorization", ASHA).contentType(MediaType.APPLICATION_JSON)
                        .content(json("text", LAPTOPS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraction.source").value("RULES"))
                .andExpect(jsonPath("$.extraction.quantity").value(25))
                .andExpect(jsonPath("$.extraction.category").value("IT_HARDWARE"))
                .andExpect(jsonPath("$.actionable").value(true))
                .andExpect(jsonPath("$.suppliers", hasSize(3)))
                .andExpect(jsonPath("$.suppliers[0].reasons").isArray())
                .andExpect(jsonPath("$.policy.approvalLevel").value("FINANCE"));

        // create with an idempotency key
        String key = UUID.randomUUID().toString();
        MvcResult created = mvc.perform(post("/api/requests").header("Authorization", ASHA).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("text", LAPTOPS)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", startsWith("http://localhost/api/requests/")))
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$.totalAmount").value(2000000.0))
                .andReturn();
        JsonNode request = mapper.readTree(created.getResponse().getContentAsString());
        long id = request.get("id").asLong();
        long version = request.get("version").asLong();

        // retry with the same key: same request, 200, replay header
        mvc.perform(post("/api/requests").header("Authorization", ASHA).header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("text", LAPTOPS)))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));

        // approve with the right version
        MvcResult approved = mvc.perform(post("/api/requests/{id}/approve", id).header("Authorization", RAVI).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"ok\",\"expectedVersion\":" + version + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andReturn();
        long newVersion = mapper.readTree(approved.getResponse().getContentAsString()).get("version").asLong();

        // second tab still holds the old version: 409 problem+json
        mvc.perform(post("/api/requests/{id}/issue-po", id).header("Authorization", BALA).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + version + "}"))
                .andExpect(status().isConflict())
                .andExpect(header().string("Content-Type", startsWith("application/problem+json")))
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/stale-version"))
                .andExpect(jsonPath("$.currentVersion").value(newVersion));

        mvc.perform(post("/api/requests/{id}/issue-po", id).header("Authorization", BALA).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"expectedVersion\":" + newVersion + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PO_ISSUED"));

        // terminal: rejecting now is an invalid transition
        mvc.perform(post("/api/requests/{id}/reject", id).header("Authorization", RAVI).contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/invalid-transition"));

        mvc.perform(get("/api/requests/{id}/audit", id).header("Authorization", ASHA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].toStatus").value("PENDING_APPROVAL"))
                .andExpect(jsonPath("$[0].actor").value("asha"))
                .andExpect(jsonPath("$[1].actor").value("ravi"))
                .andExpect(jsonPath("$[2].toStatus").value("PO_ISSUED"));

        mvc.perform(get("/api/requests").header("Authorization", ASHA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == " + id + ")].supplierName").isNotEmpty());
    }

    @Test
    void incompleteTextIs422WithMissingFields() throws Exception {
        mvc.perform(post("/api/requests").header("Authorization", ASHA).contentType(MediaType.APPLICATION_JSON)
                        .content(json("text", "need stuff soon")))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.missingFields").isArray());
    }

    @Test
    void blankTextIs400() throws Exception {
        mvc.perform(post("/api/intake/preview").header("Authorization", ASHA).contentType(MediaType.APPLICATION_JSON).content(json("text", " ")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownRequestIs404() throws Exception {
        mvc.perform(get("/api/requests/987654").header("Authorization", ASHA))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/not-found"));
    }

    @Test
    void suppliersQuotesAndAnalytics() throws Exception {
        mvc.perform(get("/api/suppliers").header("Authorization", ASHA)).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(12)));

        MvcResult quotes = mvc.perform(get("/api/suppliers/quotes").header("Authorization", ASHA).param("category", "IT_HARDWARE").param("qty", "25"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode q = mapper.readTree(quotes.getResponse().getContentAsString());
        assertThat(q.get("quotes").size() + q.get("timedOut").size()).isEqualTo(3);
        assertThat(q.get("elapsedMs").asLong()).isLessThan(1500);

        mvc.perform(get("/api/suppliers/quotes").header("Authorization", ASHA).param("category", "SPACESHIPS").param("qty", "1"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/analytics/summary").header("Authorization", ASHA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.countByStatus.PENDING_APPROVAL").isNumber())
                .andExpect(jsonPath("$.extraction.provider").value("none"))
                .andExpect(jsonPath("$.extraction.cache.capacity").value(200));
    }

    @Test
    void wrongRoleAndOwnRequestAre403AndNoTokenIs401() throws Exception {
        MvcResult created = mvc.perform(post("/api/requests").header("Authorization", PRIYA)
                        .contentType(MediaType.APPLICATION_JSON).content(json("text", LAPTOPS)))
                .andExpect(status().isCreated()).andReturn();
        long id = mapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();

        // FINANCE-level request: a manager may not decide it, even someone else's
        mvc.perform(post("/api/requests/{id}/approve", id).header("Authorization", PRIYA)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(header().string("Content-Type", startsWith("application/problem+json")))
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/forbidden"));
        // the requester can't approve it either; the "actor" body field is ignored
        mvc.perform(post("/api/requests/{id}/approve", id).header("Authorization", ASHA)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"actor\":\"ravi\"}"))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/requests")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.type").value("https://procureiq.dev/problems/unauthorized"));
        mvc.perform(get("/api/requests").header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void demoUsersAreListedWithoutSignIn() throws Exception {
        mvc.perform(get("/api/demo/users"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(5)))
                .andExpect(jsonPath("$[0].name").value("asha"));
    }

    @Test
    void openApiDocsAreServed() throws Exception {
        mvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/requests']").exists())
                .andExpect(jsonPath("$.paths['/mcp']").exists());
    }

    private String json(String... kv) throws Exception {
        var node = mapper.createObjectNode();
        for (int i = 0; i < kv.length; i += 2) {
            node.put(kv[i], kv[i + 1]);
        }
        return mapper.writeValueAsString(node);
    }
}
