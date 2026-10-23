package com.pramaan.backend.evidence;

import com.pramaan.backend.evidence.domain.EvidenceRecord;
import com.pramaan.backend.evidence.domain.EvidenceTag;
import com.pramaan.backend.evidence.domain.EvidenceVersion;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Is the evidence's metadata complete? Computed from what is stored (never persisted), so it always reflects the
 * latest version. Required: application, environment, asset (only for technical evidence), framework + control (or
 * RC), source, collected timestamp, collection cycle and evidence type. The asset is "not applicable" for document
 * and ticket sources, listed in {@link #ASSET_EXEMPT_TECHNOLOGIES}.
 */
public final class MetadataCompleteness {

    /** Technology tag values that name a document / ticket tool rather than a technical asset. */
    static final Set<String> ASSET_EXEMPT_TECHNOLOGIES = Set.of("", "unknown", "sharepoint", "servicenow", "jira",
            "github", "confluence", "manual");

    public record Result(boolean complete, List<String> missing) {}

    private MetadataCompleteness() {}

    public static Result evaluate(EvidenceRecord r) {
        EvidenceVersion v = r.latestVersion();
        List<String> missing = new ArrayList<>();
        if (blank(r.getApplicationSlug())) missing.add("application");
        if (blank(firstNonBlank(tag(r, "environment"), meta(v, "environment")))) missing.add("environment");
        String technology = tag(r, "technology") == null ? "" : tag(r, "technology").trim().toLowerCase(Locale.ROOT);
        if (!ASSET_EXEMPT_TECHNOLOGIES.contains(technology) && blank(firstNonBlank(meta(v, "asset"), tag(r, "asset")))) {
            missing.add("asset");
        }
        if (blank(r.getControlId()) || blank(r.getFramework())) missing.add("control");
        if (blank(r.getSourceSystem())) missing.add("source");
        if (v == null || v.getCollectedAt() == null) missing.add("collectedAt");
        if (blank(meta(v, CollectionCycle.KEY))) missing.add("collectionCycle");
        if (blank(tag(r, EvidenceNaming.TAG_EVIDENCE_TYPE))) missing.add("evidenceType");
        return new Result(missing.isEmpty(), List.copyOf(missing));
    }

    private static String tag(EvidenceRecord r, String key) {
        return r.getTags().stream().filter(t -> key.equals(t.getTagKey())).map(EvidenceTag::getTagValue)
                .filter(x -> x != null && !x.isBlank()).findFirst().orElse(null);
    }

    private static String meta(EvidenceVersion v, String key) {
        return v == null ? null : v.getMetadata().get(key);
    }

    private static String firstNonBlank(String a, String b) {
        return blank(a) ? b : a;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
