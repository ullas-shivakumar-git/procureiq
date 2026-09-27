package com.ullas.procureiq.service;

import com.ullas.procureiq.domain.Supplier;

/** A (possibly slow) remote call to one supplier's quoting system. */
public interface SupplierQuoteGateway {

    Quote requestQuote(Supplier supplier, int quantity);
}
