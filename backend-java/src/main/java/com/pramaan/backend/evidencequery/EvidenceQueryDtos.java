package com.pramaan.backend.evidencequery;

import com.pramaan.backend.evidencequery.IntentExtractor.Candidate;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class EvidenceQueryDtos {

    private EvidenceQueryDtos() {}

    public record AskRequest(String question) {}

    /**
     * One result row with its traceability. Evidence rows carry the evidence id, version, hash and states; a gap or
     * mapping row (no evidence behind it) has those null and says why in {@code note}.
     */
    public record QueryRow(String evidenceId, Integer version, String application, String environment, String rcId,
                           String rcName, List<String> frameworks, String source, Instant collectedAt, String sha256,
                           String implementationStatus, String auditorStatus, String integrityState, boolean mock,
                           boolean productionEvidence, String mappingLabel, String note) {}

    public record AskResponse(String question, boolean supported, String intent, String intentTitle,
                              Map<String, Object> slots, String answer, int total, boolean truncated,
                              List<QueryRow> rows, List<String> unknownNames, List<Candidate> closestIntents,
                              List<String> exampleQuestions, String note, boolean readOnly, String demoLabel) {}

    public record Example(String intent, String title, String question) {}
}
