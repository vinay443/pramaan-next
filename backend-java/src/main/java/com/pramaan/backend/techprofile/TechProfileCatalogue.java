package com.pramaan.backend.techprofile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

/**
 * Small config catalogues for the technology lifecycle: the role / evidence baseline type of a technology
 * ({@code technology-roles.json}) and the re-onboarding policy per drift item type ({@code tech-impact-policy.json}).
 */
@Component
public class TechProfileCatalogue {

    private record Role(String role, String baselineType) {}

    private final Map<String, Role> roles = new LinkedHashMap<>();
    private final Map<String, String> policy = new LinkedHashMap<>();
    private final List<String> alwaysAffected = new ArrayList<>();

    public TechProfileCatalogue(ObjectMapper mapper,
                                @Value("${pramaan.tech-profile.roles:classpath:techprofile/technology-roles.json}") Resource rolesFile,
                                @Value("${pramaan.tech-profile.policy:classpath:techprofile/tech-impact-policy.json}") Resource policyFile) {
        try (InputStream in = rolesFile.getInputStream()) {
            mapper.readTree(in).path("technologies").fields().forEachRemaining(e -> roles.put(
                    key(e.getKey()), new Role(e.getValue().path("role").asText("MIDDLEWARE"),
                            e.getValue().hasNonNull("baselineType") ? e.getValue().get("baselineType").asText() : null)));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load " + rolesFile, e);
        }
        try (InputStream in = policyFile.getInputStream()) {
            JsonNode root = mapper.readTree(in);
            root.path("recommendation").fields().forEachRemaining(e -> policy.put(e.getKey(), e.getValue().asText()));
            root.path("alwaysAffectedRcs").forEach(n -> alwaysAffected.add(n.asText()));
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load " + policyFile, e);
        }
    }

    private static String key(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    public String roleOf(String technology) {
        Role r = roles.get(key(technology));
        return r == null ? "MIDDLEWARE" : r.role();
    }

    /** DB, OS, NGINX, MIDDLEWARE ... or null when the technology is not tied to an evidence baseline type. */
    public String baselineTypeOf(String technology) {
        Role r = roles.get(key(technology));
        return r == null ? null : r.baselineType();
    }

    /** PARTIAL or FULL for a drift item type; PARTIAL when the policy does not list it. */
    public String recommendationFor(TechModels.DriftType type) {
        return policy.getOrDefault(type.name(), "PARTIAL");
    }

    public List<String> alwaysAffectedRcs() {
        return List.copyOf(alwaysAffected);
    }
}
