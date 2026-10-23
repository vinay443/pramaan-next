package com.pramaan.backend.rc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.integrations.EnterpriseIntegration;
import com.pramaan.backend.rc.RcCatalogue.RcDef;
import com.pramaan.backend.util.Hashing;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Demo evidence source for the reusable controls: one mock item per application per RC, with values taken from
 * {@code classpath:rc/rc-demo-scenarios.json}. Runs through the normal path (scheduler run executor ->
 * EvidenceIngestionService -> SHA-256 dedup / immutable versions). The collector only emits evidence; it never
 * assesses it, and the rule engine and dashboard never read the scenario file.
 *
 * <p>Not added to the default scheduler sources: the demo scheduler requests it explicitly.
 */
@Component
public class RcMockIntegration implements EnterpriseIntegration {

    public static final String SOURCE_SYSTEM = "RC_DEMO_MOCK";

    private final RcCatalogue catalogue;
    private final JsonNode scenarios;
    private final ObjectMapper mapper;

    public RcMockIntegration(RcCatalogue catalogue, ObjectMapper mapper,
                             @Value("${pramaan.rc.scenarios:classpath:rc/rc-demo-scenarios.json}") Resource resource) {
        this.catalogue = catalogue;
        this.mapper = mapper;
        try (InputStream in = resource.getInputStream()) {
            this.scenarios = mapper.readTree(in).path("applications");
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load rc demo scenarios: " + resource, e);
        }
    }

    @Override
    public String sourceSystem() {
        return SOURCE_SYSTEM;
    }

    @Override
    public boolean mock() {
        return true;
    }

    /** The RC controls are not xlsx bank-catalogue controls, so the scheduler's xlsx guard does not apply. */
    @Override
    public boolean catalogGuarded() {
        return false;
    }

    /** Tag the evidence with every framework the RC is mapped to (evidence reuse); not a compliance claim. */
    @Override
    public List<String> frameworkOverride(CollectedEvidence item) {
        return catalogue.ruleForRc(item.controlId()).map(r -> r.rc().frameworks()).orElse(null);
    }

    @Override
    public List<CollectedEvidence> collect(CollectionRequest request) {
        JsonNode app = scenarios.path(request.applicationSlug());
        if (app.isMissingNode()) {
            return List.of();
        }
        Instant asOf = request.asOf() != null ? request.asOf() : Instant.now();
        LocalDate day = asOf.atZone(ZoneOffset.UTC).toLocalDate();
        List<CollectedEvidence> out = new ArrayList<>();
        for (RcDef rc : catalogue.reusableControls()) {
            JsonNode overrides = app.path("rcs").path(rc.rcId());
            if (overrides.isMissingNode()) {
                continue;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("label", RcCatalogue.DEMO_LABEL);
            body.put("mock", true);
            body.put("productionEvidence", false);
            body.put("collector", SOURCE_SYSTEM);
            body.put("application", request.applicationSlug());
            body.put("environment", app.path("environment").asText());
            body.put("asset", app.path("asset").asText());
            body.put("technology", app.path("technology").asText());
            body.put("owner", app.path("owner").asText());
            body.put("rcId", rc.rcId());
            body.put("asOf", day.toString());
            Iterator<Map.Entry<String, JsonNode>> it = overrides.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (e.getValue().isNull()) {
                    body.remove(e.getKey());
                } else if ("scanAgeDays".equals(e.getKey())) {
                    body.put("scanDate", day.minus(e.getValue().asLong(), ChronoUnit.DAYS).toString());
                } else {
                    body.put(e.getKey(), mapper.convertValue(e.getValue(), Object.class));
                }
            }
            byte[] content;
            try {
                content = mapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            String key = rc.requirementKey();
            String env = app.path("environment").asText();
            Map<String, String> metadata = new LinkedHashMap<>();
            metadata.put("mock", "true");
            metadata.put("productionEvidence", "false");
            metadata.put("label", RcCatalogue.DEMO_LABEL);
            metadata.put("collector", SOURCE_SYSTEM);
            metadata.put("environment", env);
            metadata.put("asset", app.path("asset").asText());
            metadata.put("technology", app.path("technology").asText());
            metadata.put("rcId", rc.rcId());
            metadata.put("requirementKey", key);
            metadata.put("mappingSource", FrameworkRcMapping.SOURCE_DEMO);
            metadata.put("digest.short", Hashing.sha256Hex(content).substring(0, 12));
            Map<String, String> tags = new LinkedHashMap<>();
            tags.put("environment", env);
            tags.put("technology", rc.requirement().technology().toLowerCase());
            tags.put("evidenceType", rc.requirement().evidenceType());
            tags.put("mock", "true");
            tags.put("productionEvidence", "false");
            out.add(new CollectedEvidence(rc.rcId(), rc.frameworks().get(0), key,
                    rc.name() + " (demo)", "application/json", content,
                    asOf.truncatedTo(ChronoUnit.SECONDS), metadata, tags));
        }
        return out;
    }
}
