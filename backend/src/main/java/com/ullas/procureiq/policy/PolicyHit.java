package com.ullas.procureiq.policy;

/**
 * One retrieved section.
 *
 * @param similarity cosine similarity of question and chunk, 0..1; null in keyword mode
 * @param score      the ranking score of the active mode (RRF score, similarity, or text rank)
 */
public record PolicyHit(String slug, String title, String docType, String section, String text,
                        Double similarity, double score) {

    /** The label evaluation and citations use: stable across re-ingest, unlike chunk ids. */
    public String label() {
        return slug + "#" + section;
    }
}
