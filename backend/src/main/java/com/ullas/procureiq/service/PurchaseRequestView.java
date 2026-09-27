package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.Category;
import com.ullas.procureiq.domain.ExtractionSource;
import com.ullas.procureiq.domain.PurchaseRequest;
import com.ullas.procureiq.domain.RequestStatus;
import com.ullas.procureiq.domain.RiskFlag;
import com.ullas.procureiq.domain.Supplier;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;

/** API shape of a purchase request. Built inside the transaction so no lazy proxy escapes it. */
public record PurchaseRequestView(
        Long id,
        long version,
        String rawText,
        String itemDescription,
        Category category,
        int quantity,
        BigDecimal estimatedUnitPrice,
        BigDecimal totalAmount,
        LocalDate neededBy,
        String location,
        String requester,
        RequestStatus status,
        ApprovalLevel approvalLevel,
        Long supplierId,
        String supplierName,
        Set<RiskFlag> riskFlags,
        ExtractionSource extractedBy,
        Instant createdAt,
        Instant updatedAt) {

    public static PurchaseRequestView from(PurchaseRequest r) {
        Supplier s = r.getSelectedSupplier();
        return new PurchaseRequestView(r.getId(), r.getVersion(), r.getRawText(), r.getItemDescription(),
                r.getCategory(), r.getQuantity(), r.getEstimatedUnitPrice(), r.getTotalAmount(), r.getNeededBy(),
                r.getLocation(), r.getRequester(), r.getStatus(), r.getApprovalLevel(),
                s == null ? null : s.getId(), s == null ? null : s.getName(),
                Set.copyOf(r.getRiskFlags()), r.getExtractedBy(), r.getCreatedAt(), r.getUpdatedAt());
    }
}
