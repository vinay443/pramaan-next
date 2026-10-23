package com.pramaan.backend.techprofile;

import com.pramaan.backend.techprofile.TechModels.Impact;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public final class TechDtos {

    private TechDtos() {}

    public record BaselineView(String id, String applicationSlug, String environment, int version,
                               List<TechComponent> components, Map<String, String> platform, String source,
                               String reason, Instant capturedAt, boolean mock, String demoLabel) {}

    public record DriftItemView(String type, String technology, String role, String from, String to, String detail) {}

    public record DriftEventView(String id, String applicationSlug, String environment, int baselineVersion,
                                 String status, String recommendation, String diffHash, String source,
                                 List<DriftItemView> items, Impact impact, Map<String, Object> plan, String scanId,
                                 Instant createdAt, Instant updatedAt, Instant closedAt, boolean mock,
                                 String demoLabel) {}

    /** Result of checking one application. {@code outcome}: DRIFT_DETECTED, ALREADY_OPEN, NO_DRIFT, NO_BASELINE, NO_OBSERVATION. */
    public record CheckResult(String applicationSlug, String environment, Integer baselineVersion, String outcome,
                              String eventId, int itemCount, String recommendation) {}

    public record CheckSummary(int checked, int eventsCreated, int alreadyOpen, int noDrift, int skipped,
                               List<CheckResult> results, boolean mock, String demoLabel) {}
}
