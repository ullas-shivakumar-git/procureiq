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

import java.math.BigDecimal;

@Entity
@Table(name = "supplier", indexes = @Index(name = "idx_supplier_category", columnList = "category"))
public class Supplier {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private Category category;

    /** 0.0 to 5.0 */
    @Column(nullable = false)
    private double rating;

    @Column(nullable = false)
    private boolean preferred;

    @Column(nullable = false)
    private int avgDeliveryDays;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal typicalUnitPrice;

    @Column(nullable = false)
    private String city;

    protected Supplier() {
        // for JPA
    }

    public Supplier(String name, Category category, double rating, boolean preferred,
                    int avgDeliveryDays, BigDecimal typicalUnitPrice, String city) {
        this.name = name;
        this.category = category;
        this.rating = rating;
        this.preferred = preferred;
        this.avgDeliveryDays = avgDeliveryDays;
        this.typicalUnitPrice = typicalUnitPrice;
        this.city = city;
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Category getCategory() {
        return category;
    }

    public double getRating() {
        return rating;
    }

    public boolean isPreferred() {
        return preferred;
    }

    public int getAvgDeliveryDays() {
        return avgDeliveryDays;
    }

    public BigDecimal getTypicalUnitPrice() {
        return typicalUnitPrice;
    }

    public String getCity() {
        return city;
    }
}
