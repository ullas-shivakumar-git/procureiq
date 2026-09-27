package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.RiskFlag;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/**
 * @param unitPrice   effective unit price (stated, derived from the budget, or the supplier's typical price)
 * @param totalAmount unitPrice x quantity, or the stated budget
 * @param reasons     human-readable explanations for the UI and the audit trail
 */
public record PolicyResult(
        ApprovalLevel approvalLevel,
        BigDecimal unitPrice,
        BigDecimal totalAmount,
        Set<RiskFlag> riskFlags,
        List<String> reasons) {
}
