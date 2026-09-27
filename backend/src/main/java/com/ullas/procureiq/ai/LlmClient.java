package com.ullas.procureiq.ai;

/** Provider-neutral text completion. Implementations must honour the configured timeout. */
public interface LlmClient {

    /** "none", "anthropic" or "openai"; shown in analytics. */
    String provider();

    String model();

    boolean enabled();

    /**
     * @return the model's raw text answer
     * @throws LlmException on transport errors, timeouts, refusals or truncated output
     */
    String complete(String systemPrompt, String userMessage);
}
