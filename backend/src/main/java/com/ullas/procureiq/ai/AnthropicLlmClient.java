package com.ullas.procureiq.ai;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.ullas.procureiq.config.ProcureIqProperties;

import java.util.stream.Collectors;

/**
 * Claude via the official Anthropic Java SDK.
 *
 * <p>Current Claude models don't accept temperature; determinism comes from the strict prompt plus
 * validation. Effort is LOW because this is a short extraction, not open-ended reasoning. The model
 * thinks before answering, so max_tokens leaves room above the ~150-token JSON.
 */
public class AnthropicLlmClient implements LlmClient {

    public static final String DEFAULT_MODEL = "claude-opus-5";

    private final AnthropicClient client;
    private final String model;
    private final long maxTokens;

    public AnthropicLlmClient(ProcureIqProperties.Llm config) {
        AnthropicOkHttpClient.Builder builder = AnthropicOkHttpClient.builder()
                .apiKey(config.apiKey())
                .timeout(config.timeout())
                .maxRetries(1);
        if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
            builder.baseUrl(config.baseUrl());
        }
        this.client = builder.build();
        this.model = config.model() == null || config.model().isBlank() ? DEFAULT_MODEL : config.model();
        this.maxTokens = config.maxTokens();
    }

    @Override
    public String provider() {
        return "anthropic";
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public boolean enabled() {
        return true;
    }

    @Override
    public String complete(String systemPrompt, String userMessage) {
        MessageCreateParams params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(maxTokens)
                .system(systemPrompt)
                .outputConfig(OutputConfig.builder().effort(OutputConfig.Effort.LOW).build())
                .addUserMessage(userMessage)
                .build();
        Message response;
        try {
            response = client.messages().create(params);
        } catch (AnthropicException e) {
            throw new LlmException("Anthropic call failed: " + e.getMessage(), e);
        }

        StopReason stop = response.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stop)) {
            throw new LlmException("Model refused the request");
        }
        if (StopReason.MAX_TOKENS.equals(stop)) {
            throw new LlmException("Model output truncated at max_tokens");
        }
        String text = response.content().stream()
                .flatMap(block -> block.text().stream())
                .map(t -> t.text())
                .collect(Collectors.joining());
        if (text.isBlank()) {
            throw new LlmException("Empty model response");
        }
        return text;
    }
}
