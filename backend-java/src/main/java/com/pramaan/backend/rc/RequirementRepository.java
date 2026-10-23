package com.pramaan.backend.rc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RequirementRepository extends JpaRepository<EvidenceRequirement, UUID> {
    Optional<EvidenceRequirement> findByRequirementKey(String requirementKey);
    List<EvidenceRequirement> findByRcIdOrderByRequirementKeyAsc(String rcId);
    List<EvidenceRequirement> findAllByOrderByRequirementKeyAsc();
}
