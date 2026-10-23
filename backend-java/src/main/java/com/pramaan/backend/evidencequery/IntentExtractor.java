package com.pramaan.backend.evidencequery;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Turns a question into an intent + slot values chosen from the catalogue. The only implementation is rule-based
 * ({@link RuleBasedIntentExtractor}). An LLM-assisted extractor may be added later behind this interface, but it may
 * only pick an intent id and slot values that exist in the catalogue / database: it never writes queries or facts.
 */
public interface IntentExtractor {

    /** A resolved time range: {@code from} inclusive, {@code to} exclusive (null = open). */
    record Period(String label, Instant from, Instant to) {}

    /** An intent that nearly matched, with why it was not chosen. */
    record Candidate(String intent, String title, List<String> missingSlots, List<String> examples) {}

    /**
     * @param intent null when no single intent could be chosen
     * @param slots extracted values: application, environment, framework, frameworks, frameworkPair, rc,
     *        implementationStatus, auditorStatus, source, integrityState, period
     * @param unknownNames names in the question that match nothing in the database / catalogue
     * @param candidates closest intents when {@code intent} is null
     * @param reason why nothing was chosen (read-only refusal, ambiguity, missing slots...), else null
     */
    record Extraction(String intent, Map<String, Object> slots, List<String> unknownNames,
                      List<Candidate> candidates, String reason) {}

    Extraction extract(String question);
}
