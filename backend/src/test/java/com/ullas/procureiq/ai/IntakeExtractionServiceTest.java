package com.ullas.procureiq.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.ullas.procureiq.ai.RuleBasedIntakeExtractorTest.CLOCK;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IntakeExtractionServiceTest {

    static final String LAPTOPS = "Need 25 laptops for new joiners in Bangalore by 15 Oct, budget around 20 lakh";
    static final String GOOD_JSON = """
            {"itemDescription":"laptops","category":"IT_HARDWARE","quantity":25,"unitPrice":null,
             "totalBudget":2000000,"neededBy":"2026-10-15","location":"Bangalore"}""";

    private LlmClient llm;
    private IntakeExtractionService service;

    @BeforeEach
    void setUp() {
        llm = mock(LlmClient.class);
        when(llm.enabled()).thenReturn(true);
        when(llm.provider()).thenReturn("anthropic");
        LlmIntakeExtractor llmExtractor = new LlmIntakeExtractor(llm, new ObjectMapper(), CLOCK);
        service = new IntakeExtractionService(llmExtractor, new RuleBasedIntakeExtractor(CLOCK),
                new LruCache<>(10), llm, CLOCK);
    }

    @Test
    void validLlmJsonIsUsedAndMarkedLlm() {
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON);

        ExtractedIntake r = service.extract(LAPTOPS);

        assertThat(r.source()).isEqualTo(ExtractionSource.LLM);
        assertThat(r.category()).isEqualTo(Category.IT_HARDWARE);
        assertThat(r.totalBudget()).isEqualByComparingTo("2000000");
        assertThat(service.stats().llmSuccesses()).isEqualTo(1);
    }

    @Test
    void markdownFencedJsonStillParses() {
        when(llm.complete(anyString(), anyString())).thenReturn("```json\n" + GOOD_JSON + "\n```");
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.LLM);
    }

    @Test
    void garbageJsonFallsBackToRules() {
        when(llm.complete(anyString(), anyString())).thenReturn("Sure! Here is the data: {laptops: lots,,}");

        ExtractedIntake r = service.extract(LAPTOPS);

        assertThat(r.source()).isEqualTo(ExtractionSource.RULES);
        assertThat(r.quantity()).isEqualTo(25);
        assertThat(service.stats().fallbacks()).isEqualTo(1);
    }

    @Test
    void categoryOutsideEnumFallsBackToRules() {
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON.replace("IT_HARDWARE", "COMPUTERS"));
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
    }

    @Test
    void pastDateFallsBackToRules() {
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON.replace("2026-10-15", "2025-10-15"));
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
    }

    @Test
    void negativeQuantityFallsBackToRules() {
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON.replace("\"quantity\":25", "\"quantity\":-3"));
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
    }

    @Test
    void inventedBudgetIsRejected() {
        String text = "some laptops for the Bangalore office";
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON);
        ExtractedIntake r = service.extract(text);
        assertThat(r.source()).isEqualTo(ExtractionSource.RULES);
        assertThat(r.hasBudget()).isFalse();
    }

    @Test
    void llmExceptionFallsBackToRules() {
        when(llm.complete(anyString(), anyString())).thenThrow(new LlmException("timeout"));
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
    }

    @Test
    void secondIdenticalRequestIsServedFromCache() {
        when(llm.complete(anyString(), anyString())).thenReturn(GOOD_JSON);

        service.extract(LAPTOPS);
        service.extract("  need 25 LAPTOPS for new joiners in bangalore by 15 oct,   budget around 20 lakh. ");

        verify(llm, times(1)).complete(anyString(), anyString());
        assertThat(service.stats().cache().hits()).isEqualTo(1);
    }

    @Test
    void fallbackResultsAreNotCachedWhenLlmIsConfigured() {
        when(llm.complete(anyString(), anyString())).thenThrow(new LlmException("down")).thenReturn(GOOD_JSON);

        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
        assertThat(service.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.LLM);
    }

    @Test
    void forceRulesSkipsLlm() {
        ExtractedIntake r = service.extract(LAPTOPS, true);
        assertThat(r.source()).isEqualTo(ExtractionSource.RULES);
        verify(llm, times(0)).complete(anyString(), anyString());
    }

    @Test
    void systemPromptCarriesTodayAndCategoryEnum() {
        String prompt = new LlmIntakeExtractor(llm, new ObjectMapper(), CLOCK).systemPrompt(LocalDate.of(2026, 9, 27));
        assertThat(prompt).contains("Today's date: 2026-09-27 (Sunday)");
        assertThat(prompt).contains("IT_HARDWARE | SOFTWARE | OFFICE_SUPPLIES | FURNITURE | FACILITIES_SERVICES");
        assertThat(prompt).contains("Never invent");
    }

    @Test
    void providerNoneUsesRulesAndCachesThem() {
        LlmClient none = new NoopLlmClient();
        IntakeExtractionService offline = new IntakeExtractionService(
                new LlmIntakeExtractor(none, new ObjectMapper(), CLOCK), new RuleBasedIntakeExtractor(CLOCK),
                new LruCache<>(10), none, CLOCK);

        assertThat(offline.extract(LAPTOPS).source()).isEqualTo(ExtractionSource.RULES);
        offline.extract(LAPTOPS);
        assertThat(offline.stats().cache().hits()).isEqualTo(1);
        assertThat(offline.stats().llmCalls()).isZero();
    }
}
