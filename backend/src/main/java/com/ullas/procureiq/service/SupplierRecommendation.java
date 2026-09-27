package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.RiskFlag;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

public record SupplierRecommendation(
        Long supplierId,
        String name,
        Category category,
        String city,
        double rating,
        boolean preferred,
        int avgDeliveryDays,
        BigDecimal typicalUnitPrice,
        LocalDate expectedDelivery,
        int score,
        List<String> reasons,
        Set<RiskFlag> riskFlags) {
}
