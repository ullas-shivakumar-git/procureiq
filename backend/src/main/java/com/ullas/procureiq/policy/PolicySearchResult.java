package com.ullas.procureiq.policy;

import java.util.List;

/**
 * @param covered        false when nothing in the documents is similar enough to the question; results
 *                       is then empty, and an agent should say the policies don't cover it
 * @param bestSimilarity highest cosine similarity of any chunk in scope (null in keyword mode)
 */
public record PolicySearchResult(boolean covered, RagMode mode, Double bestSimilarity, List<PolicyHit> results) {
}
