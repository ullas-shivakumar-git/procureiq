package com.ullas.procureiq.ai;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Merges a validated LLM extraction with the rule-based one for the same text.
 *
 * <p>Measured on the eval set (scripts/eval_extraction.py), a free 3B local model gets the language
 * right but slips on arithmetic: "within 3 weeks" becomes the wrong date, "1.2 crore" becomes 12 lakh.
 * Those are exactly the tokens a regex parses exactly. So ownership is split by field:
 * <ul>
 *   <li>Rules win when they found a value: money (unit/total as a pair), needed-by date, city from the
 *       known list, category from an explicit keyword ("chairs" -> FURNITURE).</li>
 *   <li>The LLM wins for item description and quantity (phrasing like "twenty five" or "30 of them"),
 *       and fills every field the rules missed.</li>
 * </ul>
 * Every override is reported so disagreements can be logged and counted.
 */
public final class IntakeReconciler {

    public record Result(ExtractedIntake intake, List<String> overrides) {
    }

    private IntakeReconciler() {
    }

    public static Result reconcile(ExtractedIntake llm, ExtractedIntake rules) {
        List<String> overrides = new ArrayList<>();

        BigDecimal unit = llm.unitPrice();
        BigDecimal total = llm.totalBudget();
        if (rules.hasBudget()) {
            if (!sameMoney(unit, rules.unitPrice()) || !sameMoney(total, rules.totalBudget())) {
                overrides.add("money: llm unit=%s total=%s, rules unit=%s total=%s"
                        .formatted(unit, total, rules.unitPrice(), rules.totalBudget()));
            }
            unit = rules.unitPrice();
            total = rules.totalBudget();
        }

        var neededBy = pick("neededBy", llm.neededBy(), rules.neededBy(), overrides);
        var location = pick("location", llm.location(), rules.location(), overrides);
        var category = pick("category", llm.category(), rules.category(), overrides);

        String item = llm.itemDescription() != null ? llm.itemDescription() : rules.itemDescription();
        Integer quantity = llm.quantity() != null ? llm.quantity() : rules.quantity();

        return new Result(new ExtractedIntake(item, category, quantity, unit, total, neededBy, location, llm.source()),
                overrides);
    }

    /** Rules value when present (recording a disagreement), otherwise the LLM's. */
    private static <T> T pick(String field, T llmValue, T rulesValue, List<String> overrides) {
        if (rulesValue == null) {
            return llmValue;
        }
        if (llmValue != null && !Objects.equals(llmValue, rulesValue)) {
            overrides.add("%s: llm=%s, rules=%s".formatted(field, llmValue, rulesValue));
        }
        return rulesValue;
    }

    private static boolean sameMoney(BigDecimal a, BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }
}
