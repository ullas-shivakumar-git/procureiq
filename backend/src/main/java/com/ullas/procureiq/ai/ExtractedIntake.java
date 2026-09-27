package com.ullas.procureiq.ai;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Structured purchase request parsed from free text. Every field except source may be null ("unknown").
 *
 * @param unitPrice   price per unit, only when the text states one ("80k each")
 * @param totalBudget overall budget, only when the text states one ("budget around 20 lakh")
 */
public record ExtractedIntake(
        String itemDescription,
        Category category,
        Integer quantity,
        BigDecimal unitPrice,
        BigDecimal totalBudget,
        LocalDate neededBy,
        String location,
        ExtractionSource source) {

    public boolean hasBudget() {
        return unitPrice != null || totalBudget != null;
    }

    /** Field names the UI should warn about. */
    public List<String> missingFields() {
        List<String> missing = new ArrayList<>();
        if (itemDescription == null || itemDescription.isBlank()) {
            missing.add("itemDescription");
        }
        if (category == null) {
            missing.add("category");
        }
        if (quantity == null) {
            missing.add("quantity");
        }
        if (!hasBudget()) {
            missing.add("budget");
        }
        if (neededBy == null) {
            missing.add("neededBy");
        }
        if (location == null || location.isBlank()) {
            missing.add("location");
        }
        return missing;
    }

    /** Category and quantity are the minimum needed to price and route a request. */
    public boolean isActionable() {
        return category != null && quantity != null && quantity > 0;
    }
}
