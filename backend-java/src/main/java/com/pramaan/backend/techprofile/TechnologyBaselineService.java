package com.pramaan.backend.techprofile;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.application.ApplicationEntity;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned technology baselines per application + environment. The first baseline (v1) is derived from the
 * application's existing onboarding data (the typed technology column plus the split db / middleware / os lists of
 * the onboarding profile) and is captured when /onboarding/apply completes or, for applications that have none,
 * by the startup backfill. Later versions are written only by a completed re-onboarding.
 */
@Service
public class TechnologyBaselineService {

    public static final String SOURCE_ONBOARDING = "ONBOARDING_PROFILE";
    public static final String SOURCE_OBSERVED = "TECH_PROFILE_MOCK";

    private static final TypeReference<List<TechComponent>> COMPONENTS = new TypeReference<>() {};
    private static final TypeReference<Map<String, String>> PLATFORM = new TypeReference<>() {};

    private final TechBaselineRepository baselines;
    private final ApplicationRepository applications;
    private final TechProfileCatalogue catalogue;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final String defaultEnvironment;
    private final String backfillVersion;

    public TechnologyBaselineService(TechBaselineRepository baselines, ApplicationRepository applications,
                                     TechProfileCatalogue catalogue, ObjectMapper mapper, Clock clock,
                                     @Value("${pramaan.tech-profile.default-environment:PROD}") String defaultEnvironment,
                                     @Value("${pramaan.tech-profile.backfill-version:DEMO-1.0}") String backfillVersion) {
        this.baselines = baselines;
        this.applications = applications;
        this.catalogue = catalogue;
        this.mapper = mapper;
        this.clock = clock;
        this.defaultEnvironment = defaultEnvironment;
        this.backfillVersion = backfillVersion;
    }

    /** The environment the onboarding profile uses (the onboarding form's value), else the configured default. */
    public String environmentOf(ApplicationEntity app) {
        Object env = app.getOnboardingProfile() == null ? null : app.getOnboardingProfile().get("environment");
        return env == null || env.toString().isBlank() ? defaultEnvironment : env.toString().trim().toUpperCase();
    }

    /** Components + platform derived from the onboarding data. Versions are placeholders: onboarding records names only. */
    public List<TechComponent> componentsOf(ApplicationEntity app) {
        Set<String> names = new LinkedHashSet<>();
        addAll(names, app.getTechnology() == null ? List.of() : List.of(app.getTechnology().split(",")));
        Map<String, Object> profile = app.getOnboardingProfile() == null ? Map.of() : app.getOnboardingProfile();
        for (String key : List.of("dbTechnology", "middlewareTechnology", "osTechnology")) {
            Object v = profile.get(key);
            if (v instanceof List<?> l) {
                addAll(names, l.stream().map(String::valueOf).toList());
            }
        }
        List<TechComponent> out = new ArrayList<>();
        names.forEach(n -> out.add(new TechComponent(n, backfillVersion, catalogue.roleOf(n))));
        return out;
    }

    public Map<String, String> platformOf(ApplicationEntity app) {
        Map<String, String> platform = new LinkedHashMap<>();
        Object hosting = app.getOnboardingProfile() == null ? null : app.getOnboardingProfile().get("hostingCloud");
        if (hosting != null && !hosting.toString().isBlank()) {
            platform.put("hosting", hosting.toString().trim());
        }
        return platform;
    }

    private static void addAll(Set<String> names, List<String> raw) {
        raw.stream().map(String::trim).filter(s -> !s.isBlank()).forEach(names::add);
    }

    /** v1 from the onboarding data when the application has no baseline yet. Returns the existing or new baseline. */
    @Transactional
    public Optional<TechBaseline> captureIfAbsent(String slug, String reason) {
        ApplicationEntity app = applications.findBySlug(slug).orElse(null);
        if (app == null) {
            return Optional.empty();
        }
        String env = environmentOf(app);
        Optional<TechBaseline> existing = baselines.findFirstByApplicationSlugAndEnvironmentOrderByVersionDesc(slug, env);
        if (existing.isPresent()) {
            return existing;
        }
        return Optional.of(baselines.save(new TechBaseline(slug, env, 1, json(componentsOf(app)),
                json(platformOf(app)), SOURCE_ONBOARDING, reason, true, clock.instant())));
    }

    /** Baselines for every active application that has none. Returns how many were created. */
    @Transactional
    public int backfill() {
        int created = 0;
        for (ApplicationEntity app : applications.findByActiveTrueOrderBySlugAsc()) {
            if (!baselines.existsByApplicationSlug(app.getSlug())) {
                captureIfAbsent(app.getSlug(), TechBaseline.REASON_BACKFILL);
                created++;
            }
        }
        return created;
    }

    /** Next version (N+1) = the observed profile that was accepted by a completed re-onboarding. */
    @Transactional
    public TechBaseline writeNext(String slug, String environment, List<TechComponent> components,
                                  Map<String, String> platform, String source) {
        int next = baselines.findFirstByApplicationSlugAndEnvironmentOrderByVersionDesc(slug, environment)
                .map(b -> b.getVersion() + 1).orElse(1);
        return baselines.save(new TechBaseline(slug, environment, next, json(components), json(platform), source,
                TechBaseline.REASON_REONBOARDING, true, clock.instant()));
    }

    @Transactional(readOnly = true)
    public Optional<TechBaseline> latest(String slug, String environment) {
        return baselines.findFirstByApplicationSlugAndEnvironmentOrderByVersionDesc(slug, environment);
    }

    @Transactional(readOnly = true)
    public List<TechBaseline> list(String slug) {
        return slug == null || slug.isBlank() ? baselines.findAllByOrderByApplicationSlugAscEnvironmentAscVersionAsc()
                : baselines.findByApplicationSlugOrderByEnvironmentAscVersionAsc(slug.trim());
    }

    public List<TechComponent> components(TechBaseline b) {
        return read(b.getComponentsJson(), COMPONENTS);
    }

    public Map<String, String> platform(TechBaseline b) {
        return read(b.getPlatformJson(), PLATFORM);
    }

    String json(Object o) {
        try {
            return mapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    <T> T read(String json, TypeReference<T> type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw ApiException.badRequest("stored technology profile is unreadable: " + e.getOriginalMessage());
        }
    }
}
