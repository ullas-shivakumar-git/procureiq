package com.ullas.procureiq.service;

import java.util.List;

/** The text can't be turned into a request: category or quantity is missing. Maps to 422. */
public class IncompleteIntakeException extends RuntimeException {

    private final List<String> missingFields;

    public IncompleteIntakeException(List<String> missingFields) {
        super("Request needs at least a category and a quantity; missing: " + String.join(", ", missingFields));
        this.missingFields = List.copyOf(missingFields);
    }

    public List<String> getMissingFields() {
        return missingFields;
    }
}
