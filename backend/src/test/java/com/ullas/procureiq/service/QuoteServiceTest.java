package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.SupplierRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.ullas.procureiq.service.PolicyEngineTest.PROPS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QuoteServiceTest {

    private final ExecutorService pool = Executors.newFixedThreadPool(8);

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    private static Supplier s(String name, long price) {
        return new Supplier(name, Category.FURNITURE, 4.0, true, 5, BigDecimal.valueOf(price), "Pune");
    }

    @Test
    void fetchesInParallelAndDropsSuppliersPastTheDeadline() {
        SupplierRepository repo = mock(SupplierRepository.class);
        when(repo.findByCategory(Category.FURNITURE)).thenReturn(List.of(
                s("Fast", 100), s("Medium", 90), s("Slow", 80), s("Broken", 70)));

        SupplierQuoteGateway gateway = (supplier, qty) -> {
            long delay = switch (supplier.getName()) {
                case "Fast" -> 100;
                case "Medium" -> 400;
                case "Slow" -> 2_000;
                default -> throw new IllegalStateException("supplier API down");
            };
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            BigDecimal unit = supplier.getTypicalUnitPrice();
            return new Quote(null, supplier.getName(), unit, unit.multiply(BigDecimal.valueOf(qty)), 5, delay);
        };

        QuoteService service = new QuoteService(repo, gateway, pool, PROPS); // 800ms timeout
        QuoteService.QuoteResponse r = service.quotes(Category.FURNITURE, 10);

        assertThat(r.quotes()).extracting(Quote::supplierName).containsExactly("Medium", "Fast"); // cheapest first
        assertThat(r.timedOut()).containsExactlyInAnyOrder("Slow", "Broken");
        // parallel: bounded by the timeout, not 100 + 400 + 2000
        assertThat(r.elapsedMs()).isLessThan(1_500);
    }
}
