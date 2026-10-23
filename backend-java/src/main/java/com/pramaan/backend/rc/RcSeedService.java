package com.pramaan.backend.rc;

import com.pramaan.backend.rc.RcCatalogue.FrameworkDef;
import com.pramaan.backend.rc.RcCatalogue.RcDef;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent upsert of the RC reference data, keyed by natural key (framework code, rc id, requirement key,
 * framework+rc); the unique constraints are the backstop. Mapping rows are only ever inserted, never modified, so
 * a later validation of a mapping survives a restart. Rows outside the catalogue (e.g. RCs seeded by an earlier
 * wider catalogue) are removed, so a restart always ends with exactly the catalogue's RCs and mappings.
 */
@Service
public class RcSeedService {

    private final RcCatalogue catalogue;
    private final FrameworkRepository frameworks;
    private final ReusableControlRepository controls;
    private final MappingRepository mappings;
    private final RequirementRepository requirements;
    private final AssessmentRepository assessments;
    private final Clock clock;

    public RcSeedService(RcCatalogue catalogue, FrameworkRepository frameworks, ReusableControlRepository controls,
                         MappingRepository mappings, RequirementRepository requirements,
                         AssessmentRepository assessments, Clock clock) {
        this.catalogue = catalogue;
        this.frameworks = frameworks;
        this.controls = controls;
        this.mappings = mappings;
        this.requirements = requirements;
        this.assessments = assessments;
        this.clock = clock;
    }

    @Transactional
    public void seed() {
        prune();
        Instant now = clock.instant();
        List<FrameworkDef> fws = catalogue.frameworks();
        for (int i = 0; i < fws.size(); i++) {
            FrameworkDef f = fws.get(i);
            int order = i + 1;
            frameworks.findByCode(f.code()).ifPresentOrElse(
                    e -> e.refresh(f.label(), order),
                    () -> frameworks.save(new FrameworkEntity(f.code(), f.label(), order, now)));
        }
        frameworks.flush();
        for (RcDef rc : catalogue.reusableControls()) {
            controls.findByRcId(rc.rcId()).ifPresentOrElse(
                    e -> e.refresh(rc.name(), rc.domain(), null),
                    () -> controls.save(new ReusableControl(rc.rcId(), rc.name(), rc.domain(), null, now)));
        }
        controls.flush();
        for (RcDef rc : catalogue.reusableControls()) {
            for (String fw : rc.frameworks()) {
                if (mappings.findByFrameworkCodeAndRcId(fw, rc.rcId()).isEmpty()) {
                    mappings.save(new FrameworkRcMapping(fw, rc.rcId(), now));
                }
            }
            var r = rc.requirement();
            EvidenceRequirement e = requirements.findByRequirementKey(rc.requirementKey())
                    .orElseGet(() -> new EvidenceRequirement(rc.requirementKey(), rc.rcId(), now));
            e.refresh(r.description(), r.technology(), r.baselineType(), r.evidenceType(), r.expectedText(),
                    RcCatalogue.ruleId(rc.requirementKey()));
            requirements.save(e);
        }
        mappings.flush();
        requirements.flush();
    }

    /** Remove demo rows that are no longer in the catalogue (children first, to respect the foreign keys). */
    private void prune() {
        Set<String> rcIds = new HashSet<>();
        Set<String> pairs = new HashSet<>();
        Set<String> codes = new HashSet<>();
        catalogue.frameworks().forEach(f -> codes.add(f.code()));
        for (RcDef rc : catalogue.reusableControls()) {
            rcIds.add(rc.rcId());
            rc.frameworks().forEach(fw -> pairs.add(fw + "|" + rc.rcId()));
        }
        assessments.deleteAll(assessments.findAll().stream().filter(a -> !rcIds.contains(a.getRcId())).toList());
        mappings.deleteAll(mappings.findAll().stream()
                .filter(m -> !rcIds.contains(m.getRcId()) || !codes.contains(m.getFrameworkCode())
                        || (!pairs.contains(m.getFrameworkCode() + "|" + m.getRcId())
                                && FrameworkRcMapping.SOURCE_DEMO.equals(m.getMappingSource())))
                .toList());
        requirements.deleteAll(requirements.findAll().stream().filter(r -> !rcIds.contains(r.getRcId())).toList());
        controls.deleteAll(controls.findAll().stream().filter(c -> !rcIds.contains(c.getRcId())).toList());
        frameworks.deleteAll(frameworks.findAll().stream().filter(f -> !codes.contains(f.getCode())).toList());
        mappings.flush();
        controls.flush();
        frameworks.flush();
    }
}
