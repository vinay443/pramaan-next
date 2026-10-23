package com.pramaan.backend.techprofile;

import java.util.List;
import java.util.Map;

/** Plain value types shared by the technology baseline, drift detection and impact assessment. */
public final class TechModels {

    private TechModels() {}

    public static final String MOCK_LABEL = "DEMO / MOCK – NOT PRODUCTION DATA";

    /** One technology of an application's stack: name + version + role (DATABASE, OS, MIDDLEWARE, WEB_SERVER, ...). */
    public record TechComponent(String name, String version, String role) {}

    /** What a {@link TechnologyProfileSource} saw for one application + environment. */
    public record ObservedProfile(String applicationSlug, String environment, List<TechComponent> components,
                                  Map<String, String> platform, String source, boolean mock) {}

    public enum DriftType { TECH_ADDED, TECH_REMOVED, VERSION_CHANGED, PLATFORM_CHANGED }

    /** One difference between the baseline and the observed profile; {@code from}/{@code to} are versions or platform values. */
    public record DriftItemSpec(DriftType type, String technology, String role, String from, String to, String detail) {}

    public record AffectedRc(String rcId, String name, String reason) {}

    public record CoverageItem(String technology, String coverage, String evidence) {}

    /** An (application, environment, RC) whose existing assessment should be revalidated; the assessment itself is not edited. */
    public record Revalidation(String applicationSlug, String environment, String rcId) {}

    public record Impact(List<AffectedRc> affectedRcs, List<CoverageItem> coverage, String recommendation,
                         Map<String, String> itemPolicy, List<Revalidation> revalidation) {}
}
