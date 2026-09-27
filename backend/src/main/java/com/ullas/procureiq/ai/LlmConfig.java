package com.ullas.procureiq.ai;

import com.ullas.procureiq.config.ProcureIqProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Locale;

@Configuration
public class LlmConfig {

    private static final Logger log = LoggerFactory.getLogger(LlmConfig.class);

    @Bean
    public LlmClient llmClient(ProcureIqProperties props) {
        ProcureIqProperties.Llm llm = props.llm();
        if (!llm.enabled()) {
            log.info("LLM provider: none (rule-based extraction only)");
            return new NoopLlmClient();
        }
        LlmClient client = switch (llm.provider().toLowerCase(Locale.ROOT)) {
            case "anthropic" -> new AnthropicLlmClient(llm);
            case "openai", "azure" -> new OpenAiCompatibleLlmClient(llm);
            default -> throw new IllegalArgumentException(
                    "Unknown procureiq.llm.provider '" + llm.provider() + "' (expected none|anthropic|openai)");
        };
        log.info("LLM provider: {} model: {}", client.provider(), client.model());
        return client;
    }

    @Bean
    public LruCache<String, ExtractedIntake> intakeCache(ProcureIqProperties props) {
        return new LruCache<>(props.cache().capacity());
    }
}
