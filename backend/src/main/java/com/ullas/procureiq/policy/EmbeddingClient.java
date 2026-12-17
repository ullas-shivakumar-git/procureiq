package com.ullas.procureiq.policy;

import java.util.List;

/** Turns text into vectors for policy search. Implementations must honour their configured timeout. */
public interface EmbeddingClient {

    /** Stored with every document, so a model change forces a re-embed. */
    String model();

    int dimensions();

    /** One vector per text, in the same order. Used at ingestion. */
    List<float[]> embedDocuments(List<String> texts);

    /** Used for a search question. */
    float[] embedQuery(String text);
}
