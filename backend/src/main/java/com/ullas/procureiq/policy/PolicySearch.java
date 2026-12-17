package com.ullas.procureiq.policy;

/** Policy search, as the MCP tool and the answer service see it. */
public interface PolicySearch {

    int MAX_QUESTION_LENGTH = 500;
    int MAX_TOP_K = 10;

    /**
     * @param docType "policy", "contract", or null for both
     * @param topK    1..10
     * @throws EmbeddingException when the embedding model is unreachable (vector and hybrid modes)
     */
    PolicySearchResult search(String question, String docType, int topK);
}
