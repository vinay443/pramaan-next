package com.pramaan.backend.techprofile;

import com.pramaan.backend.rc.EvidenceRequirement;
import com.pramaan.backend.rc.RequirementRepository;
import com.pramaan.backend.rc.ReusableControl;
import com.pramaan.backend.rc.ReusableControlRepository;
import com.pramaan.backend.techprofile.TechModels.AffectedRc;
import com.pramaan.backend.techprofile.TechModels.CoverageItem;
import com.pramaan.backend.techprofile.TechModels.DriftItemSpec;
import com.pramaan.backend.techprofile.TechModels.DriftType;
import com.pramaan.backend.techprofile.TechModels.Impact;
import com.pramaan.backend.techprofile.TechModels.Revalidation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deterministic impact of a drift: which reusable controls rely on a changed technology (via the evidence
 * requirements' technology / baseline type), whether collection for it already exists, and the PARTIAL / FULL
 * recommendation from the policy catalogue. No LLM; existing assessments are never edited, only listed for revalidation.
 */
@Service
public class ImpactAssessmentService {

    private final RequirementRepository requirements;
    private final ReusableControlRepository controls;
    private final TechCoverageLookup coverage;
    private final TechProfileCatalogue catalogue;

    public ImpactAssessmentService(RequirementRepository requirements, ReusableControlRepository controls,
                                   TechCoverageLookup coverage, TechProfileCatalogue catalogue) {
        this.requirements = requirements;
        this.controls = controls;
        this.coverage = coverage;
        this.catalogue = catalogue;
    }

    @Transactional(readOnly = true)
    public Impact assess(String applicationSlug, String environment, List<DriftItemSpec> items) {
        Map<String, String> rcNames = controls.findAllByOrderByRcIdAsc().stream()
                .collect(Collectors.toMap(ReusableControl::getRcId, ReusableControl::getName, (a, b) -> a,
                        LinkedHashMap::new));
        List<EvidenceRequirement> reqs = requirements.findAllByOrderByRequirementKeyAsc();

        Map<String, AffectedRc> affected = new LinkedHashMap<>();
        List<CoverageItem> cov = new ArrayList<>();
        Map<String, String> itemPolicy = new LinkedHashMap<>();
        boolean full = false;
        for (DriftItemSpec item : items) {
            String rec = catalogue.recommendationFor(item.type());
            itemPolicy.put(item.type() + ":" + item.technology(), rec);
            full |= "FULL".equals(rec);
            if (item.type() == DriftType.PLATFORM_CHANGED) {
                continue; // a hosting / orchestration change is not a technology with collectors of its own
            }
            if (cov.stream().noneMatch(c -> c.technology().equalsIgnoreCase(item.technology()))) {
                cov.add(coverage.lookup(item.technology()));
            }
            String baselineType = catalogue.baselineTypeOf(item.technology());
            for (EvidenceRequirement r : reqs) {
                boolean byTech = r.getTechnology() != null && r.getTechnology().equalsIgnoreCase(item.technology());
                boolean byType = baselineType != null && baselineType.equalsIgnoreCase(r.getBaselineType());
                if (byTech || byType) {
                    affected.putIfAbsent(r.getRcId(), new AffectedRc(r.getRcId(), rcNames.get(r.getRcId()),
                            "requirement " + r.getRequirementKey() + " evidences " + (byTech ? r.getTechnology()
                                    : r.getBaselineType() + " baseline") + ", which relies on " + item.technology()));
                }
            }
        }
        for (String always : catalogue.alwaysAffectedRcs()) {
            if (rcNames.containsKey(always)) {
                affected.putIfAbsent(always, new AffectedRc(always, rcNames.get(always),
                        "inventory and ownership must be revalidated after any technology change"));
            }
        }
        String recommendation = full ? "FULL" : "PARTIAL";
        // FULL re-onboarding re-validates every reusable control; PARTIAL only the affected ones
        List<String> rcIds = full ? new ArrayList<>(rcNames.keySet()) : new ArrayList<>(affected.keySet());
        List<Revalidation> revalidation = rcIds.stream().sorted()
                .map(id -> new Revalidation(applicationSlug, environment, id)).toList();
        return new Impact(new ArrayList<>(affected.values()), cov, recommendation, itemPolicy, revalidation);
    }
}
