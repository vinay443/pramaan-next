package com.pramaan.backend.evidence.domain;

/**
 * Result of recomputing SHA-256 from the stored content of an evidence version and comparing it with the hash
 * recorded at ingestion. NOT_VERIFIED = never checked; CONTENT_UNAVAILABLE = the stored bytes could not be read.
 */
public enum IntegrityState {
    VERIFIED,
    MISMATCH,
    NOT_VERIFIED,
    CONTENT_UNAVAILABLE
}
