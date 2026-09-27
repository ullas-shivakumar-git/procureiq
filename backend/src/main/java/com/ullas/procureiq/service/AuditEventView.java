package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.AuditEvent;
import com.ullas.procureiq.domain.RequestStatus;

import java.time.Instant;

public record AuditEventView(Long id, RequestStatus fromStatus, RequestStatus toStatus, String actor, String note,
                             Instant at) {

    public static AuditEventView from(AuditEvent e) {
        return new AuditEventView(e.getId(), e.getFromStatus(), e.getToStatus(), e.getActor(), e.getNote(), e.getAt());
    }
}
