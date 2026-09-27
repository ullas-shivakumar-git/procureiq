package com.ullas.procureiq.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * A local model takes tens of seconds to load on its first call, and the first request also pays to
 * process the ~900-token system prompt. One real extraction in the background at startup does both,
 * so Ollama keeps the model loaded and the prompt prefix cached for the first real intake.
 */
@Component
public class LlmWarmup {

    private static final Logger log = LoggerFactory.getLogger(LlmWarmup.class);
    private static final int MAX_ATTEMPTS = 3;

    private final LlmIntakeExtractor extractor;
    private final LlmClient llm;

    public LlmWarmup(LlmIntakeExtractor extractor, LlmClient llm) {
        this.extractor = extractor;
        this.llm = llm;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void warmUp() {
        if (!llm.enabled()) {
            return;
        }
        Thread t = new Thread(() -> {
            // A cold load can outlast the request timeout, but the server keeps loading after we give up,
            // so a retry usually finds the model ready.
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                long start = System.nanoTime();
                try {
                    extractor.extract("Need 2 monitors for the Pune office");
                    log.info("LLM {} warmed up in {} ms", llm.model(), (System.nanoTime() - start) / 1_000_000);
                    return;
                } catch (IntakeValidationException e) {
                    log.info("LLM {} reachable (warm-up answer failed validation: {})", llm.model(), e.getMessage());
                    return;
                } catch (RuntimeException e) {
                    log.warn("LLM warm-up attempt {}/{} failed: {}", attempt, MAX_ATTEMPTS, e.getMessage());
                }
            }
            log.warn("LLM not reachable; requests fall back to the rule-based parser until it is");
        }, "llm-warmup");
        t.setDaemon(true);
        t.start();
    }
}
