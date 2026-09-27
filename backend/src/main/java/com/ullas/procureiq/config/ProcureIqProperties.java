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
        @DefaultValue Quotes quotes) {

    /**
     * @param provider  none | anthropic | openai (openai = any OpenAI-compatible API, including Azure OpenAI)
     * @param baseUrl   optional override; required for Azure (the deployment URL)
     * @param maxTokens output cap. Anthropic's current models think before answering, so this is larger than the JSON itself
     */
    public record Llm(
            @DefaultValue("none") String provider,
            String apiKey,
            String model,
            String baseUrl,
            @DefaultValue("10s") Duration timeout,
            @DefaultValue("2000") int maxTokens) {

        public boolean enabled() {
            return !"none".equalsIgnoreCase(provider) && apiKey != null && !apiKey.isBlank();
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
}
