package com.ullas.procureiq.service;

import com.ullas.procureiq.ai.ExtractedIntake;
import com.ullas.procureiq.config.ProcureIqProperties;
import com.ullas.procureiq.domain.ApprovalLevel;
import com.ullas.procureiq.domain.RiskFlag;
import com.ullas.procureiq.domain.Supplier;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Deterministic approval policy and risk checks. Thresholds come from application.yml. Nothing here
 * calls the LLM: the same input always gives the same routing, which is what an auditor needs.
 */
@Component
public class PolicyEngine {

    private final ProcureIqProperties.Policy policy;

    public PolicyEngine(ProcureIqProperties props) {
        this.policy = props.policy();
    }

    /**
     * @param supplier the chosen supplier, or null when none could be matched
     */
    public PolicyResult evaluate(ExtractedIntake intake, Supplier supplier, LocalDate today) {
        EnumSet<RiskFlag> flags = EnumSet.noneOf(RiskFlag.class);
        List<String> reasons = new ArrayList<>();
        Integer qty = intake.quantity();

        BigDecimal unit;
        BigDecimal total;
        if (intake.unitPrice() != null) {
            unit = intake.unitPrice();
            total = qty == null ? null : unit.multiply(BigDecimal.valueOf(qty));
        } else if (intake.totalBudget() != null) {
            total = intake.totalBudget();
            unit = qty == null ? null : total.divide(BigDecimal.valueOf(qty), 2, RoundingMode.HALF_UP);
        } else {
            flags.add(RiskFlag.BUDGET_MISSING);
            unit = supplier == null ? null : supplier.getTypicalUnitPrice();
            total = unit == null || qty == null ? null : unit.multiply(BigDecimal.valueOf(qty));
            reasons.add(unit == null
                    ? "No budget stated and no supplier price to estimate from"
                    : "No budget stated; estimated at %s's typical price of %s per unit"
                    .formatted(supplier.getName(), Inr.format(unit)));
        }
        if (total != null) {
            total = total.setScale(2, RoundingMode.HALF_UP);
        }

        if (supplier != null) {
            flags.addAll(supplierFlags(intake.hasBudget() ? unit : null, supplier, intake.neededBy(), today, reasons));
        }

        ApprovalLevel level = approvalLevel(total);
        reasons.add(0, levelReason(level, total));
        return new PolicyResult(level, unit, total, flags, reasons);
    }

    /**
     * Supplier-specific risks, also used to annotate each supplier recommendation.
     *
     * @param statedUnitPrice the requester's price per unit, or null when no budget was given
     */
    public Set<RiskFlag> supplierFlags(BigDecimal statedUnitPrice, Supplier supplier, LocalDate neededBy,
                                       LocalDate today, List<String> reasons) {
        EnumSet<RiskFlag> flags = EnumSet.noneOf(RiskFlag.class);
        BigDecimal typical = supplier.getTypicalUnitPrice();
        if (statedUnitPrice != null && statedUnitPrice.compareTo(typical.multiply(policy.priceTolerance())) > 0) {
            flags.add(RiskFlag.PRICE_ABOVE_MARKET);
            reasons.add("Unit price %s is more than %sx %s's typical %s"
                    .formatted(Inr.format(statedUnitPrice), policy.priceTolerance().stripTrailingZeros().toPlainString(),
                            supplier.getName(), Inr.format(typical)));
        }
        if (neededBy != null && isLate(supplier, neededBy, today)) {
            flags.add(RiskFlag.LATE_DELIVERY_RISK);
            reasons.add("%s delivers in ~%d days (by %s), after the needed-by date %s"
                    .formatted(supplier.getName(), supplier.getAvgDeliveryDays(),
                            today.plusDays(supplier.getAvgDeliveryDays()), neededBy));
        }
        if (!supplier.isPreferred()) {
            flags.add(RiskFlag.NON_PREFERRED_SUPPLIER);
            reasons.add(supplier.getName() + " is not a preferred supplier");
        }
        return flags;
    }

    public static boolean isLate(Supplier supplier, LocalDate neededBy, LocalDate today) {
        return today.plusDays(supplier.getAvgDeliveryDays()).isAfter(neededBy);
    }

    /** Below autoLimit: AUTO. Up to and including managerLimit: MANAGER. Above, or unknown: FINANCE. */
    public ApprovalLevel approvalLevel(BigDecimal total) {
        if (total == null) {
            return ApprovalLevel.FINANCE;
        }
        if (total.compareTo(policy.autoLimit()) < 0) {
            return ApprovalLevel.AUTO;
        }
        if (total.compareTo(policy.managerLimit()) <= 0) {
            return ApprovalLevel.MANAGER;
        }
        return ApprovalLevel.FINANCE;
    }

    private String levelReason(ApprovalLevel level, BigDecimal total) {
        return switch (level) {
            case AUTO -> "Total %s is below %s: auto-approved".formatted(Inr.format(total), Inr.format(policy.autoLimit()));
            case MANAGER -> "Total %s is between %s and %s: manager approval"
                    .formatted(Inr.format(total), Inr.format(policy.autoLimit()), Inr.format(policy.managerLimit()));
            case FINANCE -> total == null
                    ? "Total amount unknown: routed to finance"
                    : "Total %s is above %s: finance approval".formatted(Inr.format(total), Inr.format(policy.managerLimit()));
        };
    }
}
