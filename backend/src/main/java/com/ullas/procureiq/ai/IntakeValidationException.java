package com.ullas.procureiq.ai;

/** LLM output that parsed but broke a rule (bad enum, past date, invented budget...). Triggers the rules fallback. */
public class IntakeValidationException extends RuntimeException {

    public IntakeValidationException(String message) {
        super(message);
    }

    public IntakeValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
