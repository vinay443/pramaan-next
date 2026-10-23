package com.pramaan.backend.evidence;

import com.pramaan.backend.common.ApiException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The collection cycle label stored on every evidence version ({@code collectionCycle} in
 * evidence_version_metadata): which reporting period the evidence belongs to. Default is the UTC date of the run
 * formatted by {@code pramaan.collection-cycle.pattern} (YYYY-MM); {@code pramaan.collection-cycle.override} pins one
 * label for everything collected. Bulk upload may name its own cycle.
 */
@Component
public class CollectionCycle {

    public static final String KEY = "collectionCycle";

    private static final Pattern LABEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,39}");

    private final DateTimeFormatter formatter;
    private final String override;

    public CollectionCycle(@Value("${pramaan.collection-cycle.pattern:uuuu-MM}") String pattern,
                           @Value("${pramaan.collection-cycle.override:}") String override) {
        this.formatter = DateTimeFormatter.ofPattern(pattern).withZone(ZoneOffset.UTC);
        this.override = override == null ? "" : override.trim();
    }

    /** The default label for evidence collected at {@code at}. */
    public String forInstant(Instant at) {
        return override.isEmpty() ? formatter.format(at) : override;
    }

    /** The caller's label when it gave one (validated), otherwise the default for {@code at}. */
    public String resolve(String requested, Instant at) {
        if (requested == null || requested.isBlank()) {
            return forInstant(at);
        }
        String label = requested.trim();
        if (!LABEL.matcher(label).matches()) {
            throw ApiException.badRequest("collectionCycle must be 1-40 letters, digits, '.', '_' or '-' (e.g. 2026-10)");
        }
        return label;
    }
}
