package com.ullas.procureiq.ai;

import com.ullas.procureiq.config.ProcureIqProperties;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Exercises the real SDK request path (builder, serialization, HTTP) against a closed local port, so
 * a dependency clash with Spring Boot's managed Kotlin/Jackson versions would show up here and not
 * during a demo.
 */
class AnthropicLlmClientTest {

    @Test
    void defaultsModelAndWrapsTransportErrors() {
        ProcureIqProperties.Llm config = new ProcureIqProperties.Llm(
                "anthropic", "test-key", null, "http://127.0.0.1:9", Duration.ofSeconds(2), 2000);
        AnthropicLlmClient client = new AnthropicLlmClient(config);

        assertThat(client.model()).isEqualTo(AnthropicLlmClient.DEFAULT_MODEL);
        assertThatThrownBy(() -> client.complete("system", "<request>10 chairs</request>"))
                .isInstanceOf(LlmException.class);
    }
}
