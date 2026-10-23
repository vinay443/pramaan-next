package com.pramaan.backend.evidencequery;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/** The supported question types ({@code classpath:evidencequery/intents.json}). Config, not code: no queries live here. */
@Component
public class IntentCatalogue {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntentDef(String id, String title, int priority, List<String> requires, List<String> forbids,
                            List<String> keywords, List<String> examples, String answer, String empty, String note) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record File(List<IntentDef> intents) {}

    private final List<IntentDef> intents;

    public IntentCatalogue(ObjectMapper mapper,
                           @Value("${pramaan.evidence-query.catalogue:classpath:evidencequery/intents.json}") Resource resource) {
        try (InputStream in = resource.getInputStream()) {
            this.intents = List.copyOf(mapper.readValue(in, File.class).intents());
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load evidence query catalogue: " + resource, e);
        }
    }

    public List<IntentDef> intents() {
        return intents;
    }

    public IntentDef require(String id) {
        return intents.stream().filter(i -> i.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("unknown intent " + id));
    }
}
