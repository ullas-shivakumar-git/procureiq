package com.ullas.procureiq.policy;

/** Policy search needs Postgres with pgvector; the default H2 mode runs without it. */
public class PolicySearchDisabledException extends RuntimeException {

    public PolicySearchDisabledException() {
        super("Policy search is off. Run with the postgres profile (pgvector) and procureiq.rag.enabled=true.");
    }
}
