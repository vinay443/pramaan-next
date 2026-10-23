package com.pramaan.backend.rc;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * The RC reference catalogue ({@code classpath:rc/rc-catalogue.json}): frameworks, the demo RCs, the framework
 * mappings and the single deterministic rule of each RC. The database tables are seeded from it
 * ({@link RcSeedService}); the rule engine reads the rules from here.
 */
@Component
public class RcCatalogue {

    /** Label stamped on every demo artefact (API, evidence body, UI). */
    public static final String DEMO_LABEL = "DEMO / MOCK – NOT PRODUCTION EVIDENCE";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FrameworkDef(String code, String label) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Clause(String field, String operator, String expected) {}

    /** A date field that must be no older than {@code maxAgeDays} relative to the payload's own {@code asOf}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Freshness(String field, int maxAgeDays) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RequirementDef(String description, String technology, String baselineType, String evidenceType,
                                 List<String> required, Freshness freshness, List<Clause> criteria,
                                 String expectedText) {

        public List<String> requiredOrEmpty() {
            return required == null ? List.of() : required;
        }

        public List<Clause> criteriaOrEmpty() {
            return criteria == null ? List.of() : criteria;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RcDef(String rcId, String name, String domain, List<String> frameworks,
                        RequirementDef requirement) {

        public String requirementKey() {
            return rcId + "-R1";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record CatalogueFile(String note, List<FrameworkDef> frameworks, List<RcDef> reusableControls) {}

    /** The rule of one RC. */
    public record Rule(String requirementKey, String ruleId, RcDef rc, RequirementDef requirement) {}

    private final CatalogueFile file;
    private final Map<String, Rule> byRcId = new LinkedHashMap<>();

    public RcCatalogue(ObjectMapper mapper,
                       @Value("${pramaan.rc.catalogue:classpath:rc/rc-catalogue.json}") Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            this.file = mapper.readValue(in, CatalogueFile.class);
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load rc catalogue: " + resource, e);
        }
        for (RcDef rc : file.reusableControls()) {
            byRcId.put(rc.rcId(), new Rule(rc.requirementKey(), ruleId(rc.requirementKey()), rc, rc.requirement()));
        }
    }

    public static String ruleId(String requirementKey) {
        return "RULE-" + requirementKey;
    }

    public List<FrameworkDef> frameworks() {
        return file.frameworks();
    }

    public List<RcDef> reusableControls() {
        return file.reusableControls();
    }

    public List<Rule> rules() {
        return List.copyOf(byRcId.values());
    }

    public Optional<Rule> ruleForRc(String rcId) {
        return Optional.ofNullable(rcId == null ? null : byRcId.get(rcId.trim().toUpperCase()));
    }
}
