package com.ullas.procureiq.policy;

import tools.jackson.databind.JsonNode;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Any OpenAI-style /embeddings endpoint, written in the style of OpenAiCompatibleLlmClient. The default
 * is nomic-embed-text on the local Ollama: free, no key, 768 numbers per text.
 *
 * <p>nomic-embed-text was trained with a task prefix in front of every text ("search_document: " for
 * what is stored, "search_query: " for questions) and retrieves worse without it. Ollama does not add
 * the prefix, so this client does.
 *
 * <p>Spring AI was not used: version 1.1 needs Spring Boot 3.4 or 3.5, which would complicate the
 * later move to Boot 4, and one HTTP call does not justify a framework.
 */
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

    static final String DOCUMENT_PREFIX = "search_document: ";
    static final String QUERY_PREFIX = "search_query: ";

    private final RestClient http;
    private final String url;
    private final String model;
    private final int dimensions;
    private final boolean taskPrefixes;
    private final boolean requestDimensions;

    public OpenAiCompatibleEmbeddingClient(ProcureIqProperties.Embedding config) {
        String base = config.baseUrl().endsWith("/")
                ? config.baseUrl().substring(0, config.baseUrl().length() - 1) : config.baseUrl();
        this.url = base + "/embeddings";
        this.model = config.model();
        this.dimensions = config.dimensions();
        this.taskPrefixes = config.taskPrefixes();
        this.requestDimensions = config.requestDimensions();

        HttpClient jdk = HttpClient.newBuilder().connectTimeout(config.timeout()).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(jdk);
        factory.setReadTimeout(config.timeout());
        String key = config.apiKey();
        this.http = RestClient.builder()
                .requestFactory(factory)
                .defaultHeaders(h -> {
                    if (key != null && !key.isBlank()) {
                        h.setBearerAuth(key);
                    }
                })
                .build();
    }

    String url() {
        return url;
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public int dimensions() {
        return dimensions;
    }

    @Override
    public List<float[]> embedDocuments(List<String> texts) {
        return embed(texts.stream().map(t -> prefixed(DOCUMENT_PREFIX, t)).toList());
    }

    @Override
    public float[] embedQuery(String text) {
        return embed(List.of(prefixed(QUERY_PREFIX, text))).get(0);
    }

    private String prefixed(String prefix, String text) {
        return taskPrefixes ? prefix + text : text;
    }

    private List<float[]> embed(List<String> inputs) {
        if (inputs.isEmpty()) {
            return List.of();
        }
        JsonNode response;
        try {
            response = http.post()
                    .uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(requestDimensions
                            ? Map.of("model", model, "input", inputs, "dimensions", dimensions)
                            : Map.of("model", model, "input", inputs))
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            throw new EmbeddingException("Embedding call to " + url + " failed: " + e.getMessage(), e);
        }
        JsonNode data = response == null ? null : response.path("data");
        if (data == null || !data.isArray() || data.size() != inputs.size()) {
            throw new EmbeddingException("Expected " + inputs.size() + " embeddings from " + model);
        }
        // The API returns an index per item; don't assume the array is in input order.
        float[][] out = new float[inputs.size()][];
        for (JsonNode item : data) {
            int index = item.path("index").asInt(-1);
            JsonNode vector = item.path("embedding");
            if (index < 0 || index >= out.length || !vector.isArray()) {
                throw new EmbeddingException("Malformed embedding item from " + model);
            }
            if (vector.size() != dimensions) {
                throw new EmbeddingException("%s returned %d numbers, expected %d (procureiq.rag.embedding.dimensions)"
                        .formatted(model, vector.size(), dimensions));
            }
            float[] v = new float[dimensions];
            for (int i = 0; i < dimensions; i++) {
                v[i] = (float) vector.get(i).asDouble();
            }
            out[index] = v;
        }
        List<float[]> vectors = new ArrayList<>(out.length);
        for (float[] v : out) {
            if (v == null) {
                throw new EmbeddingException("Missing embedding in response from " + model);
            }
            vectors.add(v);
        }
        return vectors;
    }
}
