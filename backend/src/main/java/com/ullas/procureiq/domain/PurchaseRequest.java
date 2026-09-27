package com.ullas.procureiq.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

@Entity
@Table(name = "purchase_request",
        uniqueConstraints = @UniqueConstraint(name = "uk_request_idempotency_key", columnNames = "idempotency_key"),
        indexes = @Index(name = "idx_request_status", columnList = "status"))
public class PurchaseRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Optimistic lock. Hibernate adds "where version = ?" to every update and bumps it. */
    @Version
    private long version;

    @Column(name = "idempotency_key", length = 100)
    private String idempotencyKey;

    @Column(nullable = false, length = 2000)
    private String rawText;

    @Column(nullable = false)
    private String itemDescription;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Category category;

    @Column(nullable = false)
    private int quantity;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal estimatedUnitPrice;

    @Column(nullable = false, precision = 16, scale = 2)
    private BigDecimal totalAmount;

    private LocalDate neededBy;

    private String location;

    @Column(nullable = false)
    private String requester;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private RequestStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ApprovalLevel approvalLevel;

    /** LAZY so the list view doesn't load suppliers one by one; the list query uses JOIN FETCH instead. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_id")
    private Supplier selectedSupplier;

    @Convert(converter = RiskFlagsConverter.class)
    @Column(length = 200)
    private Set<RiskFlag> riskFlags = EnumSet.noneOf(RiskFlag.class);

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private ExtractionSource extractedBy;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected PurchaseRequest() {
        // for JPA
    }

    public PurchaseRequest(String idempotencyKey, String rawText, String itemDescription, Category category,
                           int quantity, BigDecimal estimatedUnitPrice, BigDecimal totalAmount,
                           LocalDate neededBy, String location, String requester, ApprovalLevel approvalLevel,
                           Supplier selectedSupplier, Set<RiskFlag> riskFlags, ExtractionSource extractedBy) {
        this.idempotencyKey = idempotencyKey;
        this.rawText = rawText;
        this.itemDescription = itemDescription;
        this.category = category;
        this.quantity = quantity;
        this.estimatedUnitPrice = estimatedUnitPrice;
        this.totalAmount = totalAmount;
        this.neededBy = neededBy;
        this.location = location;
        this.requester = requester;
        this.approvalLevel = approvalLevel;
        this.selectedSupplier = selectedSupplier;
        this.riskFlags = riskFlags.isEmpty() ? EnumSet.noneOf(RiskFlag.class) : EnumSet.copyOf(riskFlags);
        this.extractedBy = extractedBy;
        this.status = RequestStatus.PENDING_APPROVAL;
    }

    /**
     * The only way to change status. Illegal moves throw IllegalStateException, which the API maps to 409.
     *
     * @return the previous status, so the caller can write the audit event
     */
    public RequestStatus transitionTo(RequestStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalStateException(
                    "Cannot move request %s from %s to %s".formatted(id, status, next));
        }
        RequestStatus previous = status;
        status = next;
        return previous;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public long getVersion() {
        return version;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public String getRawText() {
        return rawText;
    }

    public String getItemDescription() {
        return itemDescription;
    }

    public Category getCategory() {
        return category;
    }

    public int getQuantity() {
        return quantity;
    }

    public BigDecimal getEstimatedUnitPrice() {
        return estimatedUnitPrice;
    }

    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    public LocalDate getNeededBy() {
        return neededBy;
    }

    public String getLocation() {
        return location;
    }

    public String getRequester() {
        return requester;
    }

    public RequestStatus getStatus() {
        return status;
    }

    public ApprovalLevel getApprovalLevel() {
        return approvalLevel;
    }

    public Supplier getSelectedSupplier() {
        return selectedSupplier;
    }

    public Set<RiskFlag> getRiskFlags() {
        return riskFlags;
    }

    public ExtractionSource getExtractedBy() {
        return extractedBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
