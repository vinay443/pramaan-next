package com.pramaan.backend.evidence;

import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.EvidenceVersion;

/**
 * Evidence collected by a Phase 1 predefined-query control. It records an observed value only: no automated
 * pass/warning verdict applies, a person reviews it.
 */
public final class CollectedEvidence {

    private CollectedEvidence() {}

    public static boolean awaitsHumanVerdict(EvidenceRecord record) {
        EvidenceVersion latest = record.latestVersion();
        return "PREDEFINED_QUERY".equalsIgnoreCase(record.getSourceSystem()) && latest != null
                && latest.getMetadata().containsKey("collectionStatus");
    }
}
