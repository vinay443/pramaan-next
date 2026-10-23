package com.pramaan.backend.integrations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A source of evidence from an external enterprise system.
 *
 * <p>Phase 1 provides deterministic mock implementations only. Real connectors
 * (or Go collectors calling in) can implement this same interface later.
 */
public interface EnterpriseIntegration {

    /** Stable source-system identifier, e.g. {@code MOCK_JIRA}. */
    String sourceSystem();

    boolean mock();

    List<CollectedEvidence> collect(CollectionRequest request);

    /**
     * Whether the scheduler rejects items outside the 133-control xlsx bank catalogue (default). A source whose
     * controls are not xlsx controls (the demo reusable-control collector) opts out; the evidence still goes
     * through the same ingestion path (SHA-256 dedup, immutable versions, naming/tagging).
     */
    default boolean catalogGuarded() {
        return true;
    }

    /**
     * Items the source saw but did not ingest (e.g. files rejected for their name or content), each a one-line
     * reason. Called once per source per run; the scheduler records them in that source's run summary.
     */
    default List<String> sourceNotes(List<String> applicationSlugs) {
        return List.of();
    }

    /** Exact framework set to tag an item with, or null to resolve it from the control catalogue as usual. */
    default List<String> frameworkOverride(CollectedEvidence item) {
        return null;
    }

    record CollectionRequest(String applicationSlug, List<String> frameworks, Instant asOf) {}

    record CollectedEvidence(
            String controlId,
            String framework,
            String sourceObjectId,
            String title,
            String contentType,
            byte[] content,
            Instant collectedAt,
            Map<String, String> metadata,
            Map<String, String> tags) {}
}
