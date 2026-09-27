package com.ullas.procureiq.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Any OpenAI-style /chat/completions endpoint. One client covers:
 * <ul>
 *   <li>Ollama (provider=ollama): a free model running locally, no API key</li>
 *   <li>OpenAI, Groq, OpenRouter and similar hosted APIs (provider=openai + key)</li>
 *   <li>Azure OpenAI, which Zycus uses: base-url is the deployment URL with ?api-version=..., and the key
 *       goes in the "api-key" header instead of a bearer token</li>
 * </ul>
 */
public class OpenAiCompatibleLlmClient implements LlmClient {

    public static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
    public static final String OPENAI_DEFAULT_MODEL = "gpt-4o-mini";
    public static final String OLLAMA_BASE_URL = "http://localhost:11434/v1";
    public static final String OLLAMA_DEFAULT_MODEL = "qwen2.5:3b";

    private final RestClient http;
    private final String provider;
    private final String url;
    private final String model;
    private final int maxTokens;
    private final boolean jsonMode;

    public OpenAiCompatibleLlmClient(ProcureIqProperties.Llm config) {
        boolean ollama = config.isOllama();
        this.provider = ollama ? "ollama" : "openai";
        String base = notBlank(config.baseUrl()) ? config.baseUrl() : ollama ? OLLAMA_BASE_URL : OPENAI_BASE_URL;
        this.url = chatCompletionsUrl(base);
        this.model = notBlank(config.model()) ? config.model() : ollama ? OLLAMA_DEFAULT_MODEL : OPENAI_DEFAULT_MODEL;
        this.maxTokens = config.maxTokens();
        this.jsonMode = config.jsonMode();

        HttpClient jdk = HttpClient.newBuilder().connectTimeout(config.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(config.timeout());

        boolean azure = base.contains(".azure.com");
        this.http = RestClient.builder()
                .requestFactory(factory)
                .defaultHeaders(h -> {
                    if (!config.hasKey()) {
                        return; // local Ollama
                    }
                    if (azure) {
                        h.set("api-key", config.apiKey());
                    } else {
                        h.setBearerAuth(config.apiKey());
                    }
                })
                .build();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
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

    String url() {
        return url;
    }

    @Override
    public String provider() {
        return provider;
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
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", 0);
        body.put("max_tokens", maxTokens);
        if (jsonMode) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        body.put("messages", List.of(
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
            throw new LlmException(provider + " call failed: " + e.getMessage(), e);
        }
    }
}
