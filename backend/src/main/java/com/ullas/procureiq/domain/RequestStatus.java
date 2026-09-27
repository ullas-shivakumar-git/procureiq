package com.ullas.procureiq.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Purchase request lifecycle.
 * PENDING_APPROVAL -> APPROVED | REJECTED, APPROVED -> PO_ISSUED. REJECTED and PO_ISSUED are terminal.
 */
public enum RequestStatus {
    PENDING_APPROVAL,
    APPROVED,
    REJECTED,
    PO_ISSUED;

    public Set<RequestStatus> allowedNext() {
        return switch (this) {
            case PENDING_APPROVAL -> EnumSet.of(APPROVED, REJECTED);
            case APPROVED -> EnumSet.of(PO_ISSUED);
            case REJECTED, PO_ISSUED -> EnumSet.noneOf(RequestStatus.class);
        };
    }

    public boolean canTransitionTo(RequestStatus next) {
        return allowedNext().contains(next);
    }

    public boolean isTerminal() {
        return allowedNext().isEmpty();
    }
}
