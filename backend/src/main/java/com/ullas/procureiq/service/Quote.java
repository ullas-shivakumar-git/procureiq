package com.ullas.procureiq.service;

import java.math.BigDecimal;

public record Quote(Long supplierId, String supplierName, BigDecimal unitPrice, BigDecimal total,
                    int deliveryDays, long latencyMs) {
}
