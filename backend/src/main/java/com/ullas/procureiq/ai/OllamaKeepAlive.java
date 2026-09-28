package com.ullas.procureiq.ai;

import com.ullas.procureiq.config.ProcureIqProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Ollama unloads an idle model after 5 minutes, and reloading it (~20-30 s on CPU) can outlast the
 * request timeout, so the first request after a pause fell back to rules. While the app runs, this
 * asks Ollama every 4 minutes to keep the model loaded for another 30. It uses Ollama's native
 * /api/generate with no prompt, which only loads the model and runs no inference.
 * When the app stops, Ollama frees the memory 30 minutes later.
 */
@Component
public class OllamaKeepAlive {

    private static final Logger log = LoggerFactory.getLogger(OllamaKeepAlive.class);
    static final String KEEP_ALIVE = "30m";

    private final RestClient http;
    private final String url;
    private final String model;
    private volatile Boolean reachable;

    public OllamaKeepAlive(ProcureIqProperties props) {
        ProcureIqProperties.Llm llm = props.llm();
        if (!llm.isOllama()) {
            http = null;
            url = null;
            model = null;
            return;
        }
        String base = notBlank(llm.baseUrl()) ? llm.baseUrl() : OpenAiCompatibleLlmClient.OLLAMA_BASE_URL;
        url = base.replaceAll("/v1/?$", "") + "/api/generate";
        model = notBlank(llm.model()) ? llm.model() : OpenAiCompatibleLlmClient.OLLAMA_DEFAULT_MODEL;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofMinutes(2)); // a cold load can take ~30 s
        http = RestClient.builder().requestFactory(factory).build();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    @Scheduled(initialDelay = 0, fixedDelay = 4, timeUnit = TimeUnit.MINUTES)
    public void keepLoaded() {
        if (http == null) {
            return;
        }
        try {
            http.post().uri(url)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("model", model, "keep_alive", KEEP_ALIVE))
                    .retrieve()
                    .toBodilessEntity();
            if (!Boolean.TRUE.equals(reachable)) {
                log.info("Ollama is keeping {} loaded (keep_alive {}, refreshed every 4 min)", model, KEEP_ALIVE);
            }
            reachable = true;
        } catch (RestClientException e) {
            if (!Boolean.FALSE.equals(reachable)) {
                log.warn("Ollama keep-alive failed ({}); requests use the rule parser until Ollama is back",
                        e.getMessage());
            }
            reachable = false;
        }
    }
}
