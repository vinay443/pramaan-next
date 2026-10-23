package com.pramaan.backend.techprofile;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DriftEventRepository extends JpaRepository<DriftEvent, UUID> {

    Optional<DriftEvent> findByApplicationSlugAndEnvironmentAndBaselineVersionAndDiffHash(
            String applicationSlug, String environment, int baselineVersion, String diffHash);

    List<DriftEvent> findAllByOrderByCreatedAtDescApplicationSlugAsc();

    List<DriftEvent> findByApplicationSlugOrderByCreatedAtDesc(String applicationSlug);
}
