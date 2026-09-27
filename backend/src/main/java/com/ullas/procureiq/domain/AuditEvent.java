package com.ullas.procureiq.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.time.Instant;

/** Append-only. Written in the same transaction as the status change it records. */
@Entity
@Table(name = "audit_event", indexes = @Index(name = "idx_audit_request", columnList = "request_id"))
public class AuditEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "request_id", nullable = false)
    private Long requestId;

    /** Null for the creation event. */
    @Enumerated(EnumType.STRING)
    @Column(length = 24)
    private RequestStatus fromStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RequestStatus toStatus;

    @Column(nullable = false)
    private String actor;

    @Column(length = 500)
    private String note;

    @Column(nullable = false)
    private Instant at;

    protected AuditEvent() {
        // for JPA
    }

    public AuditEvent(Long requestId, RequestStatus fromStatus, RequestStatus toStatus, String actor, String note) {
        this.requestId = requestId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actor = actor;
        this.note = note;
        this.at = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public Long getRequestId() {
        return requestId;
    }

    public RequestStatus getFromStatus() {
        return fromStatus;
    }

    public RequestStatus getToStatus() {
        return toStatus;
    }

    public String getActor() {
        return actor;
    }

    public String getNote() {
        return note;
    }

    public Instant getAt() {
        return at;
    }
}
