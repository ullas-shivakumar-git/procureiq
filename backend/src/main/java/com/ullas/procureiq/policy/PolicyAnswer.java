package com.ullas.procureiq.policy;

import com.ullas.procureiq.domain.ApprovalLevel;

import java.math.BigDecimal;
import java.util.List;

/**
 * @param covered    false when no section is similar enough; answer and citations are then empty
 * @param answer     the model's short answer, or null when the LLM is off or its answer was rejected
 * @param answeredBy "llm" or "none" (sections only)
 * @param citations  the sections the answer cites, or every matching section when there is no answer
 * @param approval   for a question with an amount: the level PolicyEngine computes, never the model
 * @param note       why there is no written answer, when there isn't one
 */
public record PolicyAnswer(boolean covered, String answer, String answeredBy, List<Citation> citations,
                           ApprovalCheck approval, String note) {

    public record Citation(int number, String slug, String title, String section, String text, Double similarity) {
    }

    public record ApprovalCheck(BigDecimal amount, ApprovalLevel level, String explanation) {
    }
}
