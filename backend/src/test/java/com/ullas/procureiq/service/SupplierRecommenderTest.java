package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.RiskFlag;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.SupplierRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static com.ullas.procureiq.service.PolicyEngineTest.PROPS;
import static com.ullas.procureiq.service.PolicyEngineTest.TODAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SupplierRecommenderTest {

    private final SupplierRepository repo = mock(SupplierRepository.class);
    private final SupplierRecommender recommender = new SupplierRecommender(repo, new PolicyEngine(PROPS));

    private static Supplier s(String name, double rating, boolean preferred, int days, long price) {
        return new Supplier(name, Category.IT_HARDWARE, rating, preferred, days, BigDecimal.valueOf(price), "Bangalore");
    }

    @Test
    void ranksByScoreWithReasonsAndFlags() {
        when(repo.findByCategory(Category.IT_HARDWARE)).thenReturn(List.of(
                s("Techwave", 4.6, true, 12, 72_000),     // 46 + 20 + 20 + 10 = 96
                s("Northstar", 4.8, true, 21, 69_000),    // 48 + 20 + 0 + 10 = 78
                s("SiliconBay", 4.1, false, 7, 78_000),   // 41 + 0 + 20 + 10 = 71
                s("Pricey", 5.0, false, 3, 95_000)));     // 50 + 0 + 20 + 0 = 70

        List<SupplierRecommendation> top = recommender.recommend(
                Category.IT_HARDWARE, new BigDecimal("80000"), TODAY.plusDays(18), TODAY, 3);

        assertThat(top).extracting(SupplierRecommendation::name).containsExactly("Techwave", "Northstar", "SiliconBay");
        assertThat(top).extracting(SupplierRecommendation::score).containsExactly(96, 78, 71);
        assertThat(top.get(0).reasons()).contains("Preferred supplier (+20)");
        assertThat(top.get(1).riskFlags()).containsExactly(RiskFlag.LATE_DELIVERY_RISK);
        assertThat(top.get(2).riskFlags()).containsExactly(RiskFlag.NON_PREFERRED_SUPPLIER);
    }

    @Test
    void noDeadlineCountsAsOnTimeAndNoBudgetGivesNoBudgetPoints() {
        when(repo.findByCategory(Category.IT_HARDWARE)).thenReturn(List.of(s("Solo", 4.0, true, 30, 50_000)));

        SupplierRecommendation r = recommender.recommend(Category.IT_HARDWARE, null, null, TODAY, 3).get(0);

        assertThat(r.score()).isEqualTo(40 + 20 + 20);
        assertThat(r.riskFlags()).isEmpty();
    }

    @Test
    void nullCategoryGivesNothing() {
        assertThat(recommender.recommend(null, null, null, TODAY, 3)).isEmpty();
    }
}
