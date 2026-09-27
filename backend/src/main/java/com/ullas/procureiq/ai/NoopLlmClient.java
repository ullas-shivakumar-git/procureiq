package com.ullas.procureiq.ai;

/** Used when procureiq.llm.provider=none or no API key is set. Extraction always goes to the rules. */
public class NoopLlmClient implements LlmClient {

    @Override
    public String provider() {
        return "none";
    }

    @Override
    public String model() {
        return "-";
    }

    @Override
    public boolean enabled() {
        return false;
    }

    @Override
    public String complete(String systemPrompt, String userMessage) {
        throw new LlmException("No LLM provider configured");
    }
}
