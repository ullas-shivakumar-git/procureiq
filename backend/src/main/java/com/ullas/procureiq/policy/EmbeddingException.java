package com.ullas.procureiq.policy;

/** The embedding model could not be reached, timed out, or answered with something unusable. */
public class EmbeddingException extends RuntimeException {

    public EmbeddingException(String message) {
        super(message);
    }

    public EmbeddingException(String message, Throwable cause) {
        super(message, cause);
    }
}
