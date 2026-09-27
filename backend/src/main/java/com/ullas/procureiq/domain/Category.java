package com.ullas.procureiq.domain;

/** The closed set of categories the LLM is allowed to return. Anything else fails validation. */
public enum Category {
    IT_HARDWARE,
    SOFTWARE,
    OFFICE_SUPPLIES,
    FURNITURE,
    FACILITIES_SERVICES
}
