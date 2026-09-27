package com.ullas.procureiq.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;

/**
 * Any OpenAI-style /chat/completions endpoint: OpenAI itself, Azure OpenAI (which Zycus uses), or
 * a local gateway. For Azure set base-url to the deployment URL including ?api-version=...; the
 * key is then sent in the "api-key" header instead of a bearer token.
 */
public class OpenAiCompatibleLlmClient implements LlmClient {

    public static final String DEFAULT_MODEL = "gpt-4o-mini";
    private static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private final RestClient http;
    private final String url;
    private final String model;
    private final int maxTokens;

    public OpenAiCompatibleLlmClient(ProcureIqProperties.Llm config) {
        String base = config.baseUrl() == null || config.baseUrl().isBlank() ? DEFAULT_BASE_URL : config.baseUrl();
        this.url = chatCompletionsUrl(base);
        this.model = config.model() == null || config.model().isBlank() ? DEFAULT_MODEL : config.model();
        this.maxTokens = config.maxTokens();

        HttpClient jdk = HttpClient.newBuilder().connectTimeout(config.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(config.timeout());

        boolean azure = base.contains(".azure.com");
        this.http = RestClient.builder()
                .requestFactory(factory)
                .defaultHeaders(h -> {
                    if (azure) {
                        h.set("api-key", config.apiKey());
                    } else {
                        h.setBearerAuth(config.apiKey());
                    }
                })
                .build();
    }

    /** Appends /chat/completions before any query string (Azure's ?api-version=...). */
    static String chatCompletionsUrl(String base) {
        int q = base.indexOf('?');
        String path = q >= 0 ? base.substring(0, q) : base;
        String query = q >= 0 ? base.substring(q) : "";
        if (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path + "/chat/completions" + query;
    }

    @Override
    public String provider() {
        return "openai";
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
        Map<String, Object> body = Map.of(
                "model", model,
                "temperature", 0,
                "max_tokens", maxTokens,
                "messages", List.of(
                        Map.of("role", "system", "content", systemPrompt),
                        Map.of("role", "user", "content", userMessage)));
        try {
            JsonNode response = http.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
            JsonNode choice = response == null ? null : response.path("choices").path(0);
            if (choice == null || choice.isMissingNode()) {
                throw new LlmException("No choices in response");
            }
            if ("length".equals(choice.path("finish_reason").asText())) {
                throw new LlmException("Model output truncated at max_tokens");
            }
            String text = choice.path("message").path("content").asText("");
            if (text.isBlank()) {
                throw new LlmException("Empty model response");
            }
            return text;
        } catch (RestClientException e) {
            throw new LlmException("OpenAI-compatible call failed: " + e.getMessage(), e);
        }
    }
}
