package com.ullas.procureiq.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ullas.procureiq.support.HashingEmbeddingClient;
import com.ullas.procureiq.support.PostgresIT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Policy search end to end on real Postgres + pgvector: ingestion, the three retrieval queries, the
 * MCP tool and the REST endpoint. Embeddings come from {@link HashingEmbeddingClient}, so this checks
 * the plumbing and SQL, not retrieval quality (that is scripts/eval_retrieval.py, on the real model).
 */
class PolicySearchIT extends PostgresIT {

    static final String ERGONEST_PENALTY = "contract-ergonest-furniture#Late delivery penalty";

    @Autowired
    PolicyIngestor ingestor;

    @Autowired
    PolicyRetriever retriever;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Test
    void startupIngestedEveryDocumentAndReingestSkipsUnchangedFiles() {
        assertThat(ingestor.counts().get("documents")).isEqualTo(20);
        assertThat(ingestor.counts().get("chunks")).isGreaterThan(100);

        PolicyIngestor.Report again = ingestor.ingest();
        assertThat(again.files()).isEqualTo(20);
        assertThat(again.unchanged()).isEqualTo(20);
        assertThat(again.embedded()).isZero();
        assertThat(again.complete()).isTrue();
    }

    @Test
    void documentWhoseFileIsGoneIsDeleted() {
        jdbc.sql("INSERT INTO policy_document (slug, title, doc_type, content_hash, embed_model) "
                + "VALUES ('policy-retired', 'Retired policy', 'policy', 'x', 'test-hashing')").update();
        assertThat(ingestor.ingest().deleted()).isEqualTo(1);
        assertThat(jdbc.sql("SELECT count(*) FROM policy_document WHERE slug = 'policy-retired'").query(Long.class).single())
                .isZero();
    }

    @Test
    void defaultModeIsVector() {
        assertThat(retriever.mode()).isEqualTo(RagMode.VECTOR);
        assertThat(retriever.search("What is ErgoNest's late delivery penalty?", null, 5).results().get(0).label())
                .isEqualTo(ERGONEST_PENALTY);
    }

    @Test
    void hybridFindsTheRightSectionFirst() {
        PolicySearchResult r = new PolicyRetriever(jdbc, new HashingEmbeddingClient(), RagMode.HYBRID, 0.2)
                .search("What is ErgoNest's late delivery penalty?", null, 5);

        assertThat(r.covered()).isTrue();
        assertThat(r.mode()).isEqualTo(RagMode.HYBRID);
        assertThat(r.results()).hasSize(5);
        assertThat(r.results().get(0).label()).isEqualTo(ERGONEST_PENALTY);
        assertThat(r.results().get(0).similarity()).isPositive();
    }

    @Test
    void vectorAndKeywordModesUseTheirOwnQueries() {
        // Built directly so each mode's SQL is exercised whatever the configured default is.
        var embeddings = new HashingEmbeddingClient();
        PolicySearchResult vector = new PolicyRetriever(jdbc, embeddings, RagMode.VECTOR, 0.2)
                .search("ErgoNest late delivery penalty", null, 3);
        PolicySearchResult keyword = new PolicyRetriever(jdbc, embeddings, RagMode.KEYWORD, 0.2)
                .search("ErgoNest late delivery penalty", null, 3);

        assertThat(vector.results().get(0).label()).isEqualTo(ERGONEST_PENALTY);
        assertThat(keyword.results().get(0).label()).isEqualTo(ERGONEST_PENALTY);
        assertThat(keyword.results().get(0).similarity()).isNull();
        // Keyword words are ORed: a question with one matching word still finds something.
        assertThat(new PolicyRetriever(jdbc, embeddings, RagMode.KEYWORD, 0.2)
                .search("zzqx warranty", null, 3).covered()).isTrue();
    }

    @Test
    void docTypeFilterKeepsOnlyThatType() {
        PolicySearchResult r = retriever.search("late delivery penalty", "policy", 5);
        assertThat(r.results()).isNotEmpty().allSatisfy(h -> assertThat(h.docType()).isEqualTo("policy"));
    }

    @Test
    void unrelatedQuestionIsNotCovered() {
        PolicySearchResult r = retriever.search("Which yoga studios offer Friday pilates?", null, 5);
        assertThat(r.covered()).isFalse();
        assertThat(r.results()).isEmpty();
        assertThat(r.bestSimilarity()).isLessThan(0.2);
    }

    @Test
    void amountsAreNormalisedBeforeSearching() {
        PolicySearchResult r = retriever.search("Who approves a purchase of ₹10,00,000?", "policy", 3);
        assertThat(r.results()).extracting(PolicyHit::slug).contains("policy-approval-limits");
    }

    // ---- MCP ----------------------------------------------------------------------------------

    private ResultActions rpc(String body) throws Exception {
        return mvc.perform(post("/mcp").header("Authorization", "Bearer demo-agent-token")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    @Test
    void mcpListsSearchPolicyAsAFifthTool() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}")
                .andExpect(jsonPath("$.result.tools", hasSize(5)))
                .andExpect(jsonPath("$.result.tools[*].name", hasItem("search_policy")));
    }

    @Test
    void mcpSearchPolicyReturnsCitedSections() throws Exception {
        String out = rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/call\",\"params\":{\"name\":\"search_policy\","
                + "\"arguments\":{\"question\":\"What is ErgoNest's late delivery penalty?\",\"doc_type\":\"contract\",\"top_k\":3}}}")
                .andExpect(jsonPath("$.result.isError").value(false))
                .andReturn().getResponse().getContentAsString();
        JsonNode payload = mapper.readTree(mapper.readTree(out).at("/result/content/0/text").asText());

        assertThat(payload.get("covered").asBoolean()).isTrue();
        assertThat(payload.get("results")).hasSize(3);
        JsonNode first = payload.get("results").get(0);
        assertThat(first.get("title").asText()).isEqualTo("ErgoNest Furniture: supply contract");
        assertThat(first.get("section").asText()).isEqualTo("Late delivery penalty");
        assertThat(first.get("text").asText()).contains("1.5%");
    }

    @Test
    void mcpSearchPolicyArgumentErrorsAreToolErrors() throws Exception {
        rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"search_policy\","
                + "\"arguments\":{\"question\":\"penalty\",\"top_k\":50}}}")
                .andExpect(jsonPath("$.result.isError").value(true));
        rpc("{\"jsonrpc\":\"2.0\",\"id\":4,\"method\":\"tools/call\",\"params\":{\"name\":\"search_policy\","
                + "\"arguments\":{\"question\":\"penalty\",\"doc_type\":\"memo\"}}}")
                .andExpect(jsonPath("$.result.isError").value(true));
    }

    // ---- REST ---------------------------------------------------------------------------------

    @Test
    void askReturnsSectionsAndThePolicyEngineLevelWithTheLlmOff() throws Exception {
        mvc.perform(post("/api/policy/ask").header("Authorization", "Bearer demo-asha-token").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Who approves a ₹4.8L order of ErgoNest chairs?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.covered").value(true))
                .andExpect(jsonPath("$.answer").doesNotExist())
                .andExpect(jsonPath("$.answeredBy").value("none"))
                .andExpect(jsonPath("$.citations[0].number").value(1))
                .andExpect(jsonPath("$.approval.level").value("MANAGER"));

        mvc.perform(post("/api/policy/ask").header("Authorization", "Bearer demo-asha-token")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"question\":\" \"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void statusReportsTheIndex() throws Exception {
        mvc.perform(get("/api/policy/status").header("Authorization", "Bearer demo-asha-token"))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.mode").value("vector"))
                .andExpect(jsonPath("$.documents").value(20));
    }
}
