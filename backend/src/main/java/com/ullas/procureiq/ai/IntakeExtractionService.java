package com.ullas.procureiq.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * cache -> LLM -> validate -> reconcile with rules (or fall back to rules entirely).
 *
 * <p>The cache key includes today's date because relative phrases ("next week") resolve differently
 * tomorrow. Rule results are only cached when no LLM is configured, so a transient LLM failure
 * doesn't pin the lower-quality answer for that text.
 */
@Service
public class IntakeExtractionService {

    private static final Logger log = LoggerFactory.getLogger(IntakeExtractionService.class);

    /** @param ruleCorrections fields where the rule parser overrode a validated LLM value (see IntakeReconciler) */
    public record Stats(String provider, String model, boolean llmEnabled, long llmCalls, long llmSuccesses,
                        long fallbacks, long ruleCorrections, LruCache.Stats cache) {
    }

    private final LlmIntakeExtractor llmExtractor;
    private final RuleBasedIntakeExtractor rules;
    private final LruCache<String, ExtractedIntake> cache;
    private final LlmClient llm;
    private final Clock clock;

    private final AtomicLong llmCalls = new AtomicLong();
    private final AtomicLong llmSuccesses = new AtomicLong();
    private final AtomicLong fallbacks = new AtomicLong();
    private final AtomicLong corrections = new AtomicLong();

    public IntakeExtractionService(LlmIntakeExtractor llmExtractor, RuleBasedIntakeExtractor rules,
                                   LruCache<String, ExtractedIntake> cache, LlmClient llm, Clock clock) {
        this.llmExtractor = llmExtractor;
        this.rules = rules;
        this.cache = cache;
        this.llm = llm;
        this.clock = clock;
    }

    public ExtractedIntake extract(String text) {
        return extract(text, false);
    }

    /** @param forceRules skip cache and LLM (the demo toggle that shows the fallback path) */
    public ExtractedIntake extract(String text, boolean forceRules) {
        if (forceRules) {
            return rules.extract(text);
        }
        String key = cacheKey(text);
        ExtractedIntake cached = cache.get(key);
        if (cached != null) {
            return cached;
        }

        if (llmExtractor.enabled()) {
            llmCalls.incrementAndGet();
            try {
                ExtractedIntake fromLlm = llmExtractor.extract(text);
                IntakeReconciler.Result merged = IntakeReconciler.reconcile(fromLlm, rules.extract(text));
                if (!merged.overrides().isEmpty()) {
                    corrections.addAndGet(merged.overrides().size());
                    log.info("Rules corrected the LLM on {}", merged.overrides());
                }
                llmSuccesses.incrementAndGet();
                cache.put(key, merged.intake());
                return merged.intake();
            } catch (LlmException | IntakeValidationException e) {
                fallbacks.incrementAndGet();
                log.warn("LLM extraction failed, falling back to rules: {}", e.getMessage());
            } catch (RuntimeException e) {
                fallbacks.incrementAndGet();
                log.warn("Unexpected LLM extraction error, falling back to rules", e);
            }
            return rules.extract(text);
        }

        ExtractedIntake result = rules.extract(text);
        cache.put(key, result);
        return result;
    }

    String cacheKey(String text) {
        String normalized = text == null ? "" : text.toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ")
                .replaceAll("[\\s.!]+$", "")
                .strip();
        return LocalDate.now(clock) + "|" + normalized;
    }

    public Stats stats() {
        return new Stats(llm.provider(), llm.model(), llm.enabled(), llmCalls.get(), llmSuccesses.get(),
                fallbacks.get(), corrections.get(), cache.stats());
    }
}
