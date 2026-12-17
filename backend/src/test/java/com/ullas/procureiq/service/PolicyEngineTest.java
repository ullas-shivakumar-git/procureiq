package com.ullas.procureiq.service;

import com.ullas.procureiq.ai.ExtractedIntake;
import com.ullas.procureiq.config.ProcureIqProperties;
import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import com.ullas.procureiq.domain.RiskFlag;
import com.ullas.procureiq.domain.Supplier;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class PolicyEngineTest {

    static final LocalDate TODAY = LocalDate.of(2026, 9, 27);

    static final ProcureIqProperties PROPS = new ProcureIqProperties(
            new ProcureIqProperties.Llm("none", null, null, null, Duration.ofSeconds(10), 400, true),
            new ProcureIqProperties.Policy(new BigDecimal("100000"), new BigDecimal("1000000"), new BigDecimal("1.2")),
            new ProcureIqProperties.Cache(200),
            new ProcureIqProperties.Quotes(Duration.ofMillis(800), 8),
            null);

    private final PolicyEngine engine = new PolicyEngine(PROPS);

    static Supplier supplier(boolean preferred, int deliveryDays, long typicalPrice) {
        return new Supplier("Acme", Category.IT_HARDWARE, 4.5, preferred, deliveryDays, BigDecimal.valueOf(typicalPrice), "Bangalore");
    }

    static ExtractedIntake intake(Integer qty, Long unit, Long total, LocalDate neededBy) {
        return new ExtractedIntake("laptops", Category.IT_HARDWARE, qty,
                unit == null ? null : BigDecimal.valueOf(unit), total == null ? null : BigDecimal.valueOf(total),
                neededBy, "Bangalore", ExtractionSource.RULES);
    }

    @Test
    void approvalThresholdBoundaries() {
        assertThat(engine.approvalLevel(new BigDecimal("99999.99"))).isEqualTo(ApprovalLevel.AUTO);
        assertThat(engine.approvalLevel(new BigDecimal("100000"))).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(engine.approvalLevel(new BigDecimal("1000000"))).isEqualTo(ApprovalLevel.MANAGER);
        assertThat(engine.approvalLevel(new BigDecimal("1000000.01"))).isEqualTo(ApprovalLevel.FINANCE);
        assertThat(engine.approvalLevel(null)).isEqualTo(ApprovalLevel.FINANCE);
    }

    @Test
    void totalBudgetIsSplitIntoUnitPrice() {
        PolicyResult r = engine.evaluate(intake(25, null, 2_000_000L, TODAY.plusDays(18)), supplier(true, 12, 72_000), TODAY);

        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.FINANCE);
        assertThat(r.unitPrice()).isEqualByComparingTo("80000");
        assertThat(r.totalAmount()).isEqualByComparingTo("2000000");
        assertThat(r.riskFlags()).isEmpty();
        assertThat(r.reasons().get(0)).contains("₹20,00,000").contains("finance");
    }

    @Test
    void unitPriceIsMultipliedByQuantity() {
        PolicyResult r = engine.evaluate(intake(4, 20_000L, null, null), supplier(true, 5, 19_000), TODAY);
        assertThat(r.totalAmount()).isEqualByComparingTo("80000");
        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.AUTO);
    }

    @Test
    void priceAboveMarketWhenOverTolerance() {
        PolicyResult over = engine.evaluate(intake(10, 90_000L, null, null), supplier(true, 5, 70_000), TODAY);
        PolicyResult atLimit = engine.evaluate(intake(10, 84_000L, null, null), supplier(true, 5, 70_000), TODAY);

        assertThat(over.riskFlags()).contains(RiskFlag.PRICE_ABOVE_MARKET);
        assertThat(atLimit.riskFlags()).doesNotContain(RiskFlag.PRICE_ABOVE_MARKET);
    }

    @Test
    void lateDeliveryWhenSupplierCannotMakeTheDate() {
        PolicyResult late = engine.evaluate(intake(5, 70_000L, null, TODAY.plusDays(10)), supplier(true, 21, 70_000), TODAY);
        PolicyResult exact = engine.evaluate(intake(5, 70_000L, null, TODAY.plusDays(21)), supplier(true, 21, 70_000), TODAY);

        assertThat(late.riskFlags()).contains(RiskFlag.LATE_DELIVERY_RISK);
        assertThat(exact.riskFlags()).doesNotContain(RiskFlag.LATE_DELIVERY_RISK);
    }

    @Test
    void nonPreferredSupplierIsFlagged() {
        PolicyResult r = engine.evaluate(intake(1, 1_000L, null, null), supplier(false, 3, 1_000), TODAY);
        assertThat(r.riskFlags()).containsExactly(RiskFlag.NON_PREFERRED_SUPPLIER);
    }

    @Test
    void missingBudgetUsesSupplierTypicalPrice() {
        PolicyResult r = engine.evaluate(intake(3, null, null, null), supplier(true, 3, 30_000), TODAY);

        assertThat(r.riskFlags()).containsExactly(RiskFlag.BUDGET_MISSING);
        assertThat(r.unitPrice()).isEqualByComparingTo("30000");
        assertThat(r.totalAmount()).isEqualByComparingTo("90000");
        assertThat(r.approvalLevel()).isEqualTo(ApprovalLevel.AUTO);
    }

    @Test
    void inrFormatting() {
        assertThat(Inr.format(new BigDecimal("2000000"))).isEqualTo("₹20,00,000");
        assertThat(Inr.format(new BigDecimal("100000"))).isEqualTo("₹1,00,000");
        assertThat(Inr.format(new BigDecimal("12000000"))).isEqualTo("₹1,20,00,000");
        assertThat(Inr.format(new BigDecimal("999"))).isEqualTo("₹999");
        assertThat(Inr.format(new BigDecimal("1000"))).isEqualTo("₹1,000");
    }
}
