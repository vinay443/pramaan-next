package com.pramaan.backend.techprofile;

import com.pramaan.backend.integrations.IntegrationRegistry;
import com.pramaan.backend.predefinedquery.PredefinedQuery;
import com.pramaan.backend.predefinedquery.PredefinedQueryCatalog;
import com.pramaan.backend.techprofile.TechModels.CoverageItem;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Whether evidence collection already exists for a technology, derived from what the code actually registers
 * (nothing hard-coded): the predefined-query catalogue, and the scheduler's simulated technology collectors
 * (sources named {@code SIM_<TECH>}). REUSE when either covers it, DEVELOPMENT_REQUIRED otherwise. The Go agents'
 * collectors are not visible to the backend, so they are not counted here.
 */
@Component
public class TechCoverageLookup {

    public static final String REUSE = "REUSE";
    public static final String DEVELOPMENT_REQUIRED = "DEVELOPMENT_REQUIRED";

    private final PredefinedQueryCatalog queries;
    private final IntegrationRegistry integrations;

    public TechCoverageLookup(PredefinedQueryCatalog queries, IntegrationRegistry integrations) {
        this.queries = queries;
        this.integrations = integrations;
    }

    public CoverageItem lookup(String technology) {
        String want = norm(technology);
        long pq = queries.all().stream().map(PredefinedQuery::technology)
                .filter(t -> t != null && !"Unknown".equalsIgnoreCase(t) && matches(want, norm(t))).count();
        List<String> sim = integrations.available().stream()
                .filter(s -> s.startsWith("SIM_") && matches(want, norm(s.substring(4)))).toList();
        if (pq == 0 && sim.isEmpty()) {
            return new CoverageItem(technology, TechCoverageLookup.DEVELOPMENT_REQUIRED,
                    "no predefined query and no scheduler collector covers " + technology);
        }
        StringBuilder ev = new StringBuilder();
        if (pq > 0) {
            ev.append("predefined-query catalogue: ").append(pq).append(" quer").append(pq == 1 ? "y" : "ies");
        }
        if (!sim.isEmpty()) {
            ev.append(ev.length() > 0 ? "; " : "").append("scheduler source ").append(String.join(", ", sim));
        }
        return new CoverageItem(technology, REUSE, ev.toString());
    }

    private static boolean matches(String want, String have) {
        return !want.isEmpty() && !have.isEmpty() && (want.equals(have) || want.startsWith(have) || have.startsWith(want));
    }

    private static String norm(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }
}
