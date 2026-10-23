package com.pramaan.backend.rc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AssessmentRepository extends JpaRepository<RcAssessment, UUID> {
    Optional<RcAssessment> findByApplicationSlugAndRequirementKey(String applicationSlug, String requirementKey);
    Optional<RcAssessment> findByApplicationSlugAndEnvironmentAndRequirementKey(String applicationSlug, String environment,
                                                                                String requirementKey);
    List<RcAssessment> findByApplicationSlugOrderByRcIdAscRequirementKeyAsc(String applicationSlug);
    List<RcAssessment> findByRcIdOrderByApplicationSlugAscRequirementKeyAsc(String rcId);
    List<RcAssessment> findAllByOrderByApplicationSlugAscRcIdAscRequirementKeyAsc();
}
