package com.ullas.procureiq.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

class OllamaKeepAliveTest {

    private static ProcureIqProperties props(String provider, String baseUrl) {
        return new ProcureIqProperties(
                new ProcureIqProperties.Llm(provider, null, null, baseUrl, Duration.ofSeconds(5), 400, true),
                new ProcureIqProperties.Policy(new BigDecimal("100000"), new BigDecimal("1000000"), new BigDecimal("1.2")),
                new ProcureIqProperties.Cache(200),
                new ProcureIqProperties.Quotes(Duration.ofMillis(800), 8),
                null);
    }

    @Test
    void asksOllamaToKeepTheDefaultModelLoaded() throws Exception {
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] out = "{\"done\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            new OllamaKeepAlive(props("ollama", base)).keepLoaded();

            assertThat(path.get()).isEqualTo("/api/generate"); // native API, not /v1
            JsonNode sent = new ObjectMapper().readTree(body.get());
            assertThat(sent.get("model").asText()).isEqualTo(OpenAiCompatibleLlmClient.OLLAMA_DEFAULT_MODEL);
            assertThat(sent.get("keep_alive").asText()).isEqualTo(OllamaKeepAlive.KEEP_ALIVE);
            assertThat(sent.has("prompt")).isFalse(); // load only, no inference
        } finally {
            server.stop(0);
        }
    }

    @Test
    void doesNothingForOtherProvidersAndSurvivesOllamaBeingDown() {
        assertThatCode(() -> new OllamaKeepAlive(props("none", null)).keepLoaded()).doesNotThrowAnyException();
        assertThatCode(() -> new OllamaKeepAlive(props("ollama", "http://127.0.0.1:9/v1")).keepLoaded())
                .doesNotThrowAnyException();
    }
}
