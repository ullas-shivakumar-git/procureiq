package com.ullas.procureiq.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.ullas.procureiq.ai.LlmClient;
import com.ullas.procureiq.ai.LlmException;
import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.service.PolicyEngine;
import com.ullas.procureiq.config.ProcureIqProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyAnswerServiceTest {

    static final List<PolicyHit> HITS = List.of(
            new PolicyHit("contract-ergonest-furniture", "ErgoNest Furniture: supply contract", "contract",
                    "Late delivery penalty", "1.5% of the delayed order value for each full week of delay.", 0.81, 0.03),
            new PolicyHit("policy-furniture", "Furniture policy", "policy", "Lead times",
                    "Plan at least 4 weeks ahead for chairs.", 0.64, 0.02));

    private final PolicyEngine engine = new PolicyEngine(new ProcureIqProperties(
            new ProcureIqProperties.Llm("none", null, null, null, Duration.ofSeconds(1), 400, true),
            new ProcureIqProperties.Policy(new BigDecimal("100000"), new BigDecimal("1000000"), new BigDecimal("1.2")),
            new ProcureIqProperties.Cache(10),
            new ProcureIqProperties.Quotes(Duration.ofMillis(800), 1),
            null));
    private final AtomicReference<String> sentToModel = new AtomicReference<>();

    private PolicyAnswerService service(PolicySearchResult result, String modelReply, boolean llmOn) {
        LlmClient llm = new LlmClient() {
            public String provider() { return llmOn ? "ollama" : "none"; }
            public String model() { return "test"; }
            public boolean enabled() { return llmOn; }
            public String complete(String system, String user) {
                sentToModel.set(user);
                if (modelReply == null) {
                    throw new LlmException("down");
                }
                return modelReply;
            }
        };
        return new PolicyAnswerService((q, type, k) -> result, llm, engine, new ObjectMapper());
    }

    private static PolicySearchResult covered() {
        return new PolicySearchResult(true, RagMode.HYBRID, 0.81, HITS);
    }

    @Test
    void answerKeepsOnlyTheCitedSections() {
        PolicyAnswer a = service(covered(), "{\"answer\":\"1.5% per week of delay.\",\"citations\":[1]}", true)
                .ask("What is ErgoNest's late delivery penalty?");

        assertThat(a.covered()).isTrue();
        assertThat(a.answeredBy()).isEqualTo("llm");
        assertThat(a.answer()).isEqualTo("1.5% per week of delay.");
        assertThat(a.citations()).extracting(PolicyAnswer.Citation::section).containsExactly("Late delivery penalty");
        assertThat(sentToModel.get()).contains("[1] ErgoNest Furniture: supply contract - Late delivery penalty")
                .contains("[2] Furniture policy - Lead times")
                .endsWith("<question>What is ErgoNest's late delivery penalty?</question>");
    }

    @Test
    void citingASectionThatWasNotSentDiscardsTheAnswer() {
        PolicyAnswer a = service(covered(), "{\"answer\":\"10% per day.\",\"citations\":[1,7]}", true).ask("penalty?");

        assertThat(a.answer()).isNull();
        assertThat(a.note()).contains("section 7");
        assertThat(a.citations()).hasSize(2); // falls back to showing what was found
    }

    @Test
    void answerWithoutCitationsOrInvalidJsonIsDiscarded() {
        assertThat(service(covered(), "{\"answer\":\"It is 1.5%.\",\"citations\":[]}", true).ask("q").answer()).isNull();
        assertThat(service(covered(), "The penalty is 1.5%", true).ask("q").answer()).isNull();
        assertThat(service(covered(), "```json\n{\"answer\":\"1.5%.\",\"citations\":[2]}\n```", true).ask("q").answer())
                .isEqualTo("1.5%.");
    }

    @Test
    void notCoveredSkipsTheModel() {
        PolicyAnswer a = service(new PolicySearchResult(false, RagMode.HYBRID, 0.31, List.of()), "unused", true)
                .ask("What is the travel expense limit?");

        assertThat(a.covered()).isFalse();
        assertThat(a.citations()).isEmpty();
        assertThat(sentToModel.get()).isNull();
    }

    @Test
    void llmOffOrDownShowsSectionsWithoutAnAnswer() {
        PolicyAnswer off = service(covered(), "unused", false).ask("penalty?");
        assertThat(off.answer()).isNull();
        assertThat(off.citations()).hasSize(2);

        PolicyAnswer down = service(covered(), null, true).ask("penalty?");
        assertThat(down.answer()).isNull();
        assertThat(down.note()).contains("did not answer");
    }

    @Test
    void amountsAreRoutedByThePolicyEngineNotTheModel() {
        PolicyAnswer a = service(covered(), "{\"answer\":\"Finance.\",\"citations\":[2]}", true)
                .ask("Who approves a ₹4.8L chair order?");

        assertThat(a.approval().level()).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(a.approval().explanation()).contains("₹4,80,000").contains("manager approval");
        // The model is told the engine's result instead of working it out, and sees the amount as words.
        assertThat(sentToModel.get()).contains("Approval engine result: A total of ₹4,80,000 needs manager approval")
                .contains("<question>Who approves a 4.8 lakh chair order?</question>");
    }
}
