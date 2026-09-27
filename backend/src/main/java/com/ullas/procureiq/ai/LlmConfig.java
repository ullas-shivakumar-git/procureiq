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
        String provider = llm.provider().toLowerCase(Locale.ROOT);
        if (!provider.equals("none") && !provider.equals("ollama") && !provider.equals("openai")) {
            throw new IllegalArgumentException(
                    "Unknown procureiq.llm.provider '" + llm.provider() + "' (expected none|ollama|openai)");
        }
        if (!llm.enabled()) {
            if (provider.equals("openai")) {
                log.warn("procureiq.llm.provider=openai but no API key is set; using the rule-based parser only");
            } else {
                log.info("LLM provider: none (rule-based extraction only)");
            }
            return new NoopLlmClient();
        }
        OpenAiCompatibleLlmClient client = new OpenAiCompatibleLlmClient(llm);
        log.info("LLM provider: {} model: {} url: {} timeout: {}", client.provider(), client.model(), client.url(),
                llm.timeout());
        return client;
    }

    @Bean
    public LruCache<String, ExtractedIntake> intakeCache(ProcureIqProperties props) {
        return new LruCache<>(props.cache().capacity());
    }
}
