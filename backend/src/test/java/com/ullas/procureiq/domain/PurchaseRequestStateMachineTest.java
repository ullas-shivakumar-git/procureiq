package com.ullas.procureiq.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PurchaseRequestStateMachineTest {

    private static PurchaseRequest newRequest() {
        return new PurchaseRequest("key-1", "Need 5 chairs", "chairs", Category.FURNITURE, 5,
                BigDecimal.valueOf(10_000), BigDecimal.valueOf(50_000), LocalDate.now().plusDays(30),
                "Bangalore", "asha", ApprovalLevel.AUTO, null, Set.of(), ExtractionSource.RULES);
    }

    @Test
    void newRequestStartsPending() {
        assertThat(newRequest().getStatus()).isEqualTo(RequestStatus.PENDING_APPROVAL);
    }

    @Test
    void happyPathPendingToApprovedToPoIssued() {
        PurchaseRequest r = newRequest();
        assertThat(r.transitionTo(RequestStatus.APPROVED)).isEqualTo(RequestStatus.PENDING_APPROVAL);
        assertThat(r.transitionTo(RequestStatus.PO_ISSUED)).isEqualTo(RequestStatus.APPROVED);
        assertThat(r.getStatus()).isEqualTo(RequestStatus.PO_ISSUED);
        assertThat(r.getStatus().isTerminal()).isTrue();
    }

    @Test
    void pendingCanBeRejected() {
        PurchaseRequest r = newRequest();
        r.transitionTo(RequestStatus.REJECTED);
        assertThat(r.getStatus().isTerminal()).isTrue();
    }

    @Test
    void cannotIssuePoBeforeApproval() {
        PurchaseRequest r = newRequest();
        assertThatThrownBy(() -> r.transitionTo(RequestStatus.PO_ISSUED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("PENDING_APPROVAL")
                .hasMessageContaining("PO_ISSUED");
        assertThat(r.getStatus()).isEqualTo(RequestStatus.PENDING_APPROVAL);
    }

    @Test
    void terminalStatesAllowNothing() {
        PurchaseRequest r = newRequest();
        r.transitionTo(RequestStatus.REJECTED);
        for (RequestStatus next : RequestStatus.values()) {
            assertThatThrownBy(() -> r.transitionTo(next)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test
    void cannotApproveTwice() {
        PurchaseRequest r = newRequest();
        r.transitionTo(RequestStatus.APPROVED);
        assertThatThrownBy(() -> r.transitionTo(RequestStatus.APPROVED)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void riskFlagConverterRoundTrips() {
        RiskFlagsConverter c = new RiskFlagsConverter();
        Set<RiskFlag> flags = Set.of(RiskFlag.LATE_DELIVERY_RISK, RiskFlag.BUDGET_MISSING);
        String column = c.convertToDatabaseColumn(flags);
        assertThat(column).isEqualTo("BUDGET_MISSING,LATE_DELIVERY_RISK");
        assertThat(c.convertToEntityAttribute(column)).containsExactlyInAnyOrderElementsOf(flags);
        assertThat(c.convertToEntityAttribute("")).isEmpty();
    }
}
