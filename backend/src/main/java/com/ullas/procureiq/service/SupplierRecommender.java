package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.SupplierRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Score = rating x 10 (max 50) + preferred 20 + on-time delivery 20 + under budget 10.
 * Every point comes with a reason string, so the ranking can be explained to a requester.
 */
@Component
public class SupplierRecommender {

    private final SupplierRepository suppliers;
    private final PolicyEngine policy;

    public SupplierRecommender(SupplierRepository suppliers, PolicyEngine policy) {
        this.suppliers = suppliers;
        this.policy = policy;
    }

    /**
     * @param statedUnitPrice requester's per-unit budget, or null if none was given
     * @param neededBy        null means "no deadline", which counts as on time
     */
    public List<SupplierRecommendation> recommend(Category category, BigDecimal statedUnitPrice,
                                                  LocalDate neededBy, LocalDate today, int limit) {
        if (category == null) {
            return List.of();
        }
        return suppliers.findByCategory(category).stream()
                .map(s -> score(s, statedUnitPrice, neededBy, today))
                .sorted(Comparator.comparingInt(SupplierRecommendation::score).reversed()
                        .thenComparing(Comparator.comparingDouble(SupplierRecommendation::rating).reversed())
                        .thenComparing(SupplierRecommendation::name))
                .limit(limit)
                .toList();
    }

    SupplierRecommendation score(Supplier s, BigDecimal statedUnitPrice, LocalDate neededBy, LocalDate today) {
        List<String> reasons = new ArrayList<>();
        int ratingPoints = (int) Math.min(50, Math.round(s.getRating() * 10));
        int score = ratingPoints;
        reasons.add("Rated %.1f/5 (+%d)".formatted(s.getRating(), ratingPoints));

        if (s.isPreferred()) {
            score += 20;
            reasons.add("Preferred supplier (+20)");
        }

        LocalDate eta = today.plusDays(s.getAvgDeliveryDays());
        if (neededBy == null) {
            score += 20;
            reasons.add("No deadline given; typical delivery %d days (+20)".formatted(s.getAvgDeliveryDays()));
        } else if (!PolicyEngine.isLate(s, neededBy, today)) {
            score += 20;
            reasons.add("Delivers by %s, before %s (+20)".formatted(eta, neededBy));
        } else {
            reasons.add("Typical delivery %s misses %s (+0)".formatted(eta, neededBy));
        }

        if (statedUnitPrice != null) {
            if (s.getTypicalUnitPrice().compareTo(statedUnitPrice) <= 0) {
                score += 10;
                reasons.add("Typical price %s is within budget of %s/unit (+10)"
                        .formatted(Inr.format(s.getTypicalUnitPrice()), Inr.format(statedUnitPrice)));
            } else {
                reasons.add("Typical price %s is over budget of %s/unit (+0)"
                        .formatted(Inr.format(s.getTypicalUnitPrice()), Inr.format(statedUnitPrice)));
            }
        }

        var flags = policy.supplierFlags(statedUnitPrice, s, neededBy, today, new ArrayList<>());
        return new SupplierRecommendation(s.getId(), s.getName(), s.getCategory(), s.getCity(), s.getRating(),
                s.isPreferred(), s.getAvgDeliveryDays(), s.getTypicalUnitPrice(), eta, score, reasons, flags);
    }
}
