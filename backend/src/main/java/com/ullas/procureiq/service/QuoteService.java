package com.ullas.procureiq.service;

import com.ullas.procureiq.config.ProcureIqProperties;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.Supplier;
import com.ullas.procureiq.repo.SupplierRepository;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Asks every supplier in a category for a quote in parallel, and gives each one the same deadline.
 * Wall-clock time is about the timeout, not the sum of all latencies. Slow suppliers are left out
 * of the answer rather than slowing it down.
 *
 * <p>completeOnTimeout finishes the returned future but doesn't interrupt the worker; the pool is
 * bounded, so a slow gateway can at worst tie up poolSize threads until it returns.
 */
@Service
public class QuoteService {

    public record QuoteResponse(Category category, int quantity, List<Quote> quotes, List<String> timedOut,
                                long elapsedMs, long timeoutMs) {
    }

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(QuoteService.class);

    private final SupplierRepository suppliers;
    private final SupplierQuoteGateway gateway;
    private final ExecutorService executor;
    private final Duration timeout;

    public QuoteService(SupplierRepository suppliers, SupplierQuoteGateway gateway,
                        @Qualifier("quoteExecutor") ExecutorService executor, ProcureIqProperties props) {
        this.suppliers = suppliers;
        this.gateway = gateway;
        this.executor = executor;
        this.timeout = props.quotes().timeout();
    }

    public QuoteResponse quotes(Category category, int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive");
        }
        long start = System.nanoTime();
        List<Supplier> candidates = suppliers.findByCategory(category);

        List<CompletableFuture<Quote>> futures = candidates.stream()
                .map(s -> CompletableFuture.supplyAsync(() -> gateway.requestQuote(s, quantity), executor)
                        .completeOnTimeout(null, timeout.toMillis(), TimeUnit.MILLISECONDS)
                        .exceptionally(ex -> null))
                .toList();
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();

        List<Quote> quotes = new ArrayList<>();
        List<String> timedOut = new ArrayList<>();
        for (int i = 0; i < candidates.size(); i++) {
            Quote q = futures.get(i).join();
            if (q == null) {
                timedOut.add(candidates.get(i).getName());
            } else {
                quotes.add(q);
            }
        }
        quotes.sort(Comparator.comparing(Quote::total));
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        log.info("Quotes for {} x {}: {} answered, dropped {} (deadline {} ms), took {} ms",
                quantity, category, quotes.size(), timedOut, timeout.toMillis(), elapsed);
        return new QuoteResponse(category, quantity, quotes, timedOut, elapsed, timeout.toMillis());
    }
}
