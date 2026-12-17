package com.ullas.procureiq.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the real HTTP client against a local fake /chat/completions server. */
class OpenAiCompatibleLlmClientTest {

    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private final AtomicReference<String> lastAuth = new AtomicReference<>();
    private final AtomicReference<String> lastApiKey = new AtomicReference<>();
    private volatile String reply;
    private volatile int status = 200;
    private volatile long delayMs = 0;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            lastAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastApiKey.set(exchange.getRequestHeaders().getFirst("api-key"));
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] out = reply.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String base() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
    }

    private static ProcureIqProperties.Llm config(String provider, String key, String base, Duration timeout) {
        return new ProcureIqProperties.Llm(provider, key, null, base, timeout, 400, true);
    }

    private static String completion(String content, String finishReason) {
        return "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":"
                + new ObjectMapper().valueToTree(content) + "},\"finish_reason\":\"" + finishReason + "\"}]}";
    }

    @Test
    void ollamaSendsJsonModeTemperatureZeroAndNoAuth() throws Exception {
        reply = completion("{\"quantity\":5}", "stop");
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(config("ollama", null, base(), Duration.ofSeconds(5)));

        assertThat(client.provider()).isEqualTo("ollama");
        assertThat(client.model()).isEqualTo(OpenAiCompatibleLlmClient.OLLAMA_DEFAULT_MODEL);
        assertThat(client.complete("sys", "user")).isEqualTo("{\"quantity\":5}");

        JsonNode sent = new ObjectMapper().readTree(lastBody.get());
        assertThat(sent.get("model").asText()).isEqualTo("qwen2.5:3b");
        assertThat(sent.get("temperature").asInt()).isZero();
        assertThat(sent.at("/response_format/type").asText()).isEqualTo("json_object");
        assertThat(sent.at("/messages/0/role").asText()).isEqualTo("system");
        assertThat(sent.at("/messages/1/content").asText()).isEqualTo("user");
        assertThat(lastAuth.get()).isNull();
    }

    @Test
    void hostedProviderSendsBearerKey() {
        reply = completion("{}", "stop");
        new OpenAiCompatibleLlmClient(config("openai", "sk-test", base(), Duration.ofSeconds(5))).complete("s", "u");
        assertThat(lastAuth.get()).isEqualTo("Bearer sk-test");
        assertThat(lastApiKey.get()).isNull();
    }

    @Test
    void truncatedOutputIsAnError() {
        reply = completion("{\"quantity\":", "length");
        var client = new OpenAiCompatibleLlmClient(config("ollama", null, base(), Duration.ofSeconds(5)));
        assertThatThrownBy(() -> client.complete("s", "u")).isInstanceOf(LlmException.class).hasMessageContaining("truncated");
    }

    @Test
    void httpErrorIsAnLlmException() {
        status = 404;
        reply = "{\"error\":{\"message\":\"model 'nope' not found\"}}";
        var client = new OpenAiCompatibleLlmClient(config("ollama", null, base(), Duration.ofSeconds(5)));
        assertThatThrownBy(() -> client.complete("s", "u")).isInstanceOf(LlmException.class);
    }

    @Test
    void slowServerTimesOut() {
        delayMs = 1_500;
        reply = completion("{}", "stop");
        var client = new OpenAiCompatibleLlmClient(config("ollama", null, base(), Duration.ofMillis(300)));
        long start = System.nanoTime();
        assertThatThrownBy(() -> client.complete("s", "u")).isInstanceOf(LlmException.class);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1_400);
    }

    @Test
    void openAiWithoutKeyIsDisabled() {
        assertThat(config("openai", "", null, Duration.ofSeconds(1)).enabled()).isFalse();
        assertThat(config("ollama", null, null, Duration.ofSeconds(1)).enabled()).isTrue();
        assertThat(config("none", "x", null, Duration.ofSeconds(1)).enabled()).isFalse();
    }

    @Test
    void appendsPathForOpenAi() {
        assertThat(OpenAiCompatibleLlmClient.chatCompletionsUrl("https://api.openai.com/v1/"))
                .isEqualTo("https://api.openai.com/v1/chat/completions");
    }

    @Test
    void keepsAzureApiVersionQuery() {
        assertThat(OpenAiCompatibleLlmClient.chatCompletionsUrl(
                "https://example.openai.azure.com/openai/deployments/gpt4o?api-version=2024-10-21"))
                .isEqualTo("https://example.openai.azure.com/openai/deployments/gpt4o/chat/completions?api-version=2024-10-21");
    }
}
