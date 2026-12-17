package com.ullas.procureiq.policy;

import java.util.Locale;

/** Which retriever runs; procureiq.rag.mode switches it so the evaluation can compare all three. */
public enum RagMode {
    /** Postgres full-text search only. Needs no embedding model. */
    KEYWORD,
    /** Cosine similarity over pgvector embeddings only. */
    VECTOR,
    /** Top 20 by vector and top 20 by keyword, merged by Reciprocal Rank Fusion. */
    HYBRID;

    public static RagMode parse(String value) {
        try {
            return valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("procureiq.rag.mode must be keyword, vector or hybrid, not '" + value + "'");
        }
    }
}
