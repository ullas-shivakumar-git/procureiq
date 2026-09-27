package com.ullas.procureiq.service;

import com.ullas.procureiq.ai.IntakeExtractionService;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.RequestStatus;
import com.ullas.procureiq.repo.PurchaseRequestRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class AnalyticsService {

    public record CategorySpendView(Category category, BigDecimal total, long count) {
    }

    public record Summary(long totalRequests, BigDecimal totalSpend, List<CategorySpendView> spendByCategory,
                          Map<RequestStatus, Long> countByStatus, IntakeExtractionService.Stats extraction) {
    }

    private final PurchaseRequestRepository requests;
    private final IntakeExtractionService extraction;

    public AnalyticsService(PurchaseRequestRepository requests, IntakeExtractionService extraction) {
        this.requests = requests;
        this.extraction = extraction;
    }

    /** Aggregates run in SQL (GROUP BY), not by loading every request into memory. */
    @Transactional(readOnly = true)
    public Summary summary() {
        List<CategorySpendView> spend = requests.spendByCategory().stream()
                .map(c -> new CategorySpendView(c.getCategory(), c.getTotal(), c.getCount()))
                .sorted((a, b) -> b.total().compareTo(a.total()))
                .toList();
        Map<RequestStatus, Long> byStatus = new EnumMap<>(RequestStatus.class);
        for (RequestStatus s : RequestStatus.values()) {
            byStatus.put(s, 0L);
        }
        requests.countByStatus().forEach(sc -> byStatus.put(sc.getStatus(), sc.getCount()));
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        BigDecimal totalSpend = spend.stream().map(CategorySpendView::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Summary(total, totalSpend, spend, byStatus, extraction.stats());
    }
}
