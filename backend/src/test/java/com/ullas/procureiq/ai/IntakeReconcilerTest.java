package com.ullas.procureiq.ai;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class IntakeReconcilerTest {

    private static ExtractedIntake intake(String item, Category cat, Integer qty, Long unit, Long total,
                                          LocalDate date, String city, ExtractionSource src) {
        return new ExtractedIntake(item, cat, qty, unit == null ? null : BigDecimal.valueOf(unit),
                total == null ? null : BigDecimal.valueOf(total), date, city, src);
    }

    @Test
    void rulesOwnMoneyDatesCitiesAndKeywordCategories() {
        // What qwen2.5:3b actually returned for "200 desktops ... total 1.2 crore" / "within 3 weeks" etc.
        ExtractedIntake llm = intake("Desktops", Category.OFFICE_SUPPLIES, 200, null, 1_200_000L,
                LocalDate.of(2026, 10, 24), "Bangalore", ExtractionSource.LLM);
        ExtractedIntake rules = intake("desktops", Category.IT_HARDWARE, 200, null, 12_000_000L,
                LocalDate.of(2026, 10, 18), "Hyderabad", ExtractionSource.RULES);

        IntakeReconciler.Result r = IntakeReconciler.reconcile(llm, rules);

        assertThat(r.intake().totalBudget()).isEqualByComparingTo("12000000");
        assertThat(r.intake().neededBy()).isEqualTo(LocalDate.of(2026, 10, 18));
        assertThat(r.intake().location()).isEqualTo("Hyderabad");
        assertThat(r.intake().category()).isEqualTo(Category.IT_HARDWARE);
        assertThat(r.intake().itemDescription()).isEqualTo("Desktops");
        assertThat(r.intake().source()).isEqualTo(ExtractionSource.LLM);
        assertThat(r.overrides()).hasSize(4);
    }

    @Test
    void llmOwnsQuantityAndItemAndFillsGaps() {
        // "twenty five laptops ...": rules read 20 + "five laptops"; no budget/date/city found by rules.
        ExtractedIntake llm = intake("laptops", Category.IT_HARDWARE, 25, 70_000L, null,
                LocalDate.of(2026, 11, 20), "Pune", ExtractionSource.LLM);
        ExtractedIntake rules = intake("five laptops", Category.IT_HARDWARE, 20, null, null, null, null, ExtractionSource.RULES);

        IntakeReconciler.Result r = IntakeReconciler.reconcile(llm, rules);

        assertThat(r.intake().quantity()).isEqualTo(25);
        assertThat(r.intake().itemDescription()).isEqualTo("laptops");
        assertThat(r.intake().unitPrice()).isEqualByComparingTo("70000");
        assertThat(r.intake().neededBy()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(r.intake().location()).isEqualTo("Pune");
        assertThat(r.overrides()).isEmpty();
    }

    @Test
    void moneyIsTakenFromRulesAsAPair() {
        ExtractedIntake llm = intake("chairs", Category.FURNITURE, 40, null, 480_000L, null, null, ExtractionSource.LLM);
        ExtractedIntake rules = intake("chairs", Category.FURNITURE, 40, 12_000L, null, null, null, ExtractionSource.RULES);

        IntakeReconciler.Result r = IntakeReconciler.reconcile(llm, rules);

        assertThat(r.intake().unitPrice()).isEqualByComparingTo("12000");
        assertThat(r.intake().totalBudget()).isNull();
        assertThat(r.overrides()).singleElement().asString().startsWith("money");
    }
}
