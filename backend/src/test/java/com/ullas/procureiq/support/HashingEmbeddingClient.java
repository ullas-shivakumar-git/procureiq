package com.ullas.procureiq.support;

import com.ullas.procureiq.policy.EmbeddingClient;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * A stand-in for the embedding model in tests: each word adds 1 to one of 768 slots, then the vector
 * is normalised. Texts that share words get a high cosine similarity, which is enough to test the SQL,
 * the fusion and the "not covered" logic without Ollama. Retrieval quality is measured separately, on
 * the real model, by scripts/eval_retrieval.py.
 */
public class HashingEmbeddingClient implements EmbeddingClient {

    public static final int DIMENSIONS = 768;

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "of", "for", "to", "in", "on", "and", "or", "what", "which", "who",
            "how", "do", "does", "if", "it", "its", "s", "be", "by", "at", "with", "from", "this", "that", "i", "we");

    @Override
    public String model() {
        return "test-hashing";
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    @Override
    public List<float[]> embedDocuments(List<String> texts) {
        return texts.stream().map(HashingEmbeddingClient::vector).toList();
    }

    @Override
    public float[] embedQuery(String text) {
        return vector(text);
    }

    static float[] vector(String text) {
        float[] v = new float[DIMENSIONS];
        for (String word : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (word.isEmpty() || STOP_WORDS.contains(word)) {
                continue;
            }
            String stem = word.length() > 3 && word.endsWith("s") ? word.substring(0, word.length() - 1) : word;
            v[Math.floorMod(stem.hashCode(), DIMENSIONS)] += 1;
        }
        double norm = 0;
        for (float x : v) {
            norm += x * x;
        }
        if (norm == 0) {
            v[0] = 1; // pgvector rejects cosine distance on an all-zero vector
            return v;
        }
        float scale = (float) (1 / Math.sqrt(norm));
        for (int i = 0; i < v.length; i++) {
            v[i] *= scale;
        }
        return v;
    }
}
