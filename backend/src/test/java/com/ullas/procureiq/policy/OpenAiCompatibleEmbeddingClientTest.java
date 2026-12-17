package com.ullas.procureiq.policy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs the real HTTP client against a local fake /embeddings server. */
class OpenAiCompatibleEmbeddingClientTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;
    private final AtomicReference<String> lastBody = new AtomicReference<>();
    private volatile String reply;
    private volatile int status = 200;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/embeddings", exchange -> {
            lastBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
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

    private OpenAiCompatibleEmbeddingClient client(int dims, boolean prefixes) {
        return new OpenAiCompatibleEmbeddingClient(new ProcureIqProperties.Embedding(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1/", "nomic-embed-text", null,
                Duration.ofSeconds(5), dims, prefixes, false));
    }

    @Test
    void addsNomicTaskPrefixesAndKeepsInputOrder() throws Exception {
        // Items come back out of order; the index field decides where each goes.
        reply = """
                {"data":[{"index":1,"embedding":[0.0,1.0,0.0]},{"index":0,"embedding":[1.0,0.0,0.0]}]}""";
        List<float[]> vectors = client(3, true).embedDocuments(List.of("first", "second"));

        assertThat(vectors.get(0)).containsExactly(1f, 0f, 0f);
        assertThat(vectors.get(1)).containsExactly(0f, 1f, 0f);
        JsonNode body = mapper.readTree(lastBody.get());
        assertThat(body.get("model").asString()).isEqualTo("nomic-embed-text");
        assertThat(body.get("input").get(0).asString()).isEqualTo("search_document: first");

        reply = """
                {"data":[{"index":0,"embedding":[0.5,0.5,0.0]}]}""";
        client(3, true).embedQuery("late penalty?");
        assertThat(mapper.readTree(lastBody.get()).get("input").get(0).asString()).isEqualTo("search_query: late penalty?");
    }

    @Test
    void prefixesCanBeTurnedOffForOtherModels() throws Exception {
        reply = """
                {"data":[{"index":0,"embedding":[1.0,0.0]}]}""";
        client(2, false).embedQuery("hello");
        assertThat(mapper.readTree(lastBody.get()).get("input").get(0).asString()).isEqualTo("hello");
    }

    @Test
    void asksHostedModelsForTheColumnSize() throws Exception {
        reply = """
                {"data":[{"index":0,"embedding":[1.0,0.0]}]}""";
        new OpenAiCompatibleEmbeddingClient(new ProcureIqProperties.Embedding(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "text-embedding-3-small", "key",
                Duration.ofSeconds(5), 2, false, true)).embedQuery("hello");
        JsonNode body = mapper.readTree(lastBody.get());
        assertThat(body.get("dimensions").asInt()).isEqualTo(2);
        assertThat(body.get("input").get(0).asString()).isEqualTo("hello");
    }

    @Test
    void wrongDimensionCountIsAnError() {
        reply = """
                {"data":[{"index":0,"embedding":[1.0,0.0]}]}""";
        assertThatThrownBy(() -> client(768, true).embedQuery("x"))
                .isInstanceOf(EmbeddingException.class).hasMessageContaining("expected 768");
    }

    @Test
    void httpErrorsAndUnreachableServersAreEmbeddingExceptions() {
        status = 500;
        reply = "{\"error\":\"model not found\"}";
        assertThatThrownBy(() -> client(3, true).embedQuery("x")).isInstanceOf(EmbeddingException.class);

        OpenAiCompatibleEmbeddingClient down = new OpenAiCompatibleEmbeddingClient(new ProcureIqProperties.Embedding(
                "http://127.0.0.1:1/v1", "nomic-embed-text", null, Duration.ofSeconds(1), 3, true, false));
        assertThatThrownBy(() -> down.embedQuery("x")).isInstanceOf(EmbeddingException.class);
    }
}
