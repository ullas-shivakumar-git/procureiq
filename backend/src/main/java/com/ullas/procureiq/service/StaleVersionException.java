package com.ullas.procureiq.service;

/** The client acted on an old copy: its expectedVersion no longer matches the row. Maps to 409. */
public class StaleVersionException extends RuntimeException {

    private final long currentVersion;

    public StaleVersionException(Long id, long expected, long current) {
        super("Request %d was updated by someone else (expected version %d, current %d)".formatted(id, expected, current));
        this.currentVersion = current;
    }

    public long getCurrentVersion() {
        return currentVersion;
    }
}
