package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Supplier;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Stand-in for real supplier APIs. Latency and price are derived from the supplier id, so the demo
 * is repeatable: some suppliers answer in ~300ms, others take over a second and get dropped.
 */
@Component
public class SimulatedQuoteGateway implements SupplierQuoteGateway {

    @Override
    public Quote requestQuote(Supplier supplier, int quantity) {
        long id = supplier.getId() == null ? 1 : supplier.getId();
        long latency = 150 + (id * 283) % 1000;
        try {
            Thread.sleep(latency);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("quote interrupted", e);
        }
        BigDecimal volumeDiscount = quantity >= 50 ? new BigDecimal("0.92")
                : quantity >= 10 ? new BigDecimal("0.96") : BigDecimal.ONE;
        BigDecimal jitter = new BigDecimal("0.95").add(BigDecimal.valueOf((id * 7) % 10, 2));
        BigDecimal unit = supplier.getTypicalUnitPrice().multiply(volumeDiscount).multiply(jitter)
                .setScale(2, RoundingMode.HALF_UP);
        return new Quote(supplier.getId(), supplier.getName(), unit,
                unit.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP),
                supplier.getAvgDeliveryDays(), latency);
    }
}
