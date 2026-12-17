package com.ullas.procureiq.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.math.BigDecimal;
import java.time.Duration;

@ConfigurationProperties(prefix = "procureiq")
public record ProcureIqProperties(
        @DefaultValue Llm llm,
        @DefaultValue Policy policy,
        @DefaultValue Cache cache,
        @DefaultValue Quotes quotes,
        @DefaultValue Rag rag) {

    /**
     * @param provider  none | ollama | openai. Both LLM providers speak the OpenAI /chat/completions API:
     *                  "ollama" is a free local model (no key), "openai" is any hosted OpenAI-compatible
     *                  endpoint (OpenAI, Azure OpenAI, Groq, OpenRouter...) and needs a key
     * @param baseUrl   optional override; for Azure, the deployment URL
     * @param maxTokens output cap; the JSON answer is ~100 tokens
     * @param jsonMode  send response_format=json_object so the server constrains output to valid JSON
     */
    public record Llm(
            @DefaultValue("none") String provider,
            String apiKey,
            String model,
            String baseUrl,
            @DefaultValue("10s") Duration timeout,
            @DefaultValue("400") int maxTokens,
            @DefaultValue("true") boolean jsonMode) {

        public boolean isOllama() {
            return "ollama".equalsIgnoreCase(provider);
        }

        public boolean hasKey() {
            return apiKey != null && !apiKey.isBlank();
        }

        /** A local Ollama needs no key; hosted endpoints do. */
        public boolean enabled() {
            return !"none".equalsIgnoreCase(provider) && (isOllama() || hasKey());
        }
    }

    /**
     * Totals below autoLimit are auto-approved, up to managerLimit need a manager, above that finance.
     */
    public record Policy(
            @DefaultValue("100000") BigDecimal autoLimit,
            @DefaultValue("1000000") BigDecimal managerLimit,
            @DefaultValue("1.2") BigDecimal priceTolerance) {
    }

    public record Cache(@DefaultValue("200") int capacity) {
    }

    public record Quotes(
            @DefaultValue("800ms") Duration timeout,
            @DefaultValue("8") int poolSize) {
    }

    /**
     * Policy search (RAG) over the synthetic documents in resources/policies. Needs Postgres with pgvector,
     * so only the postgres profile turns it on.
     *
     * @param mode          vector (default), hybrid (vector + keyword, fused) or keyword; switchable for the evaluation
     * @param minSimilarity below this best cosine similarity a question counts as "not covered"
     * @param ingest        background (default: the app starts at once), blocking (tests), or off
     */
    public record Rag(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("vector") String mode,
            @DefaultValue("0.64") double minSimilarity,
            @DefaultValue("background") String ingest,
            @DefaultValue Embedding embedding) {
    }

    /**
     * Any OpenAI-compatible /embeddings endpoint. The default is nomic-embed-text on the local Ollama.
     *
     * @param taskPrefixes add "search_document: " / "search_query: " in front of the text, which
     *                     nomic-embed-text expects and Ollama does not add; turn off for other models
     * @param requestDimensions send "dimensions" in the request, for models that can shorten their
     *                     vectors (OpenAI text-embedding-3-*), so they fit the vector(768) column
     */
    public record Embedding(
            @DefaultValue("http://localhost:11434/v1") String baseUrl,
            @DefaultValue("nomic-embed-text") String model,
            String apiKey,
            @DefaultValue("20s") Duration timeout,
            @DefaultValue("768") int dimensions,
            @DefaultValue("true") boolean taskPrefixes,
            @DefaultValue("false") boolean requestDimensions) {
    }
}
