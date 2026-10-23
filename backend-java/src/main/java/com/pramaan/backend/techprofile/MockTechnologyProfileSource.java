package com.pramaan.backend.techprofile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.techprofile.TechModels.ObservedProfile;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** DEMO / MOCK – NOT PRODUCTION DATA: observed profiles read from {@code tech-observed-scenarios.json}. */
@Component
public class MockTechnologyProfileSource implements TechnologyProfileSource {

    public static final String SOURCE = "TECH_PROFILE_MOCK";

    private final JsonNode applications;
    private final TechProfileCatalogue catalogue;

    public MockTechnologyProfileSource(ObjectMapper mapper, TechProfileCatalogue catalogue,
                                       @Value("${pramaan.tech-profile.scenarios:classpath:techprofile/tech-observed-scenarios.json}")
                                       Resource resource) {
        this.catalogue = catalogue;
        try (InputStream in = resource.getInputStream()) {
            this.applications = mapper.readTree(in).path("applications");
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load tech observed scenarios: " + resource, e);
        }
    }

    @Override
    public String sourceSystem() {
        return SOURCE;
    }

    @Override
    public Optional<ObservedProfile> observe(String applicationSlug, String environment) {
        JsonNode node = applications.path(applicationSlug).path(environment);
        if (node.isMissingNode()) {
            return Optional.empty();
        }
        List<TechComponent> components = new ArrayList<>();
        for (JsonNode c : node.path("components")) {
            String name = c.path("name").asText();
            String role = c.hasNonNull("role") ? c.get("role").asText() : catalogue.roleOf(name);
            components.add(new TechComponent(name, c.path("version").asText(), role));
        }
        Map<String, String> platform = new LinkedHashMap<>();
        node.path("platform").fields().forEachRemaining(e -> platform.put(e.getKey(), e.getValue().asText()));
        return Optional.of(new ObservedProfile(applicationSlug, environment, components, platform, SOURCE, true));
    }
}
