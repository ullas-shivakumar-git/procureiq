package com.ullas.procureiq.repo;

import com.ullas.procureiq.domain.Category;

import java.math.BigDecimal;

/** Spring Data interface projection for the spend-by-category aggregate. */
public interface CategorySpend {

    Category getCategory();

    BigDecimal getTotal();

    Long getCount();
}
