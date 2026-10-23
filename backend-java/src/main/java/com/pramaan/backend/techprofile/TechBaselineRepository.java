package com.pramaan.backend.techprofile;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TechBaselineRepository extends JpaRepository<TechBaseline, UUID> {

    Optional<TechBaseline> findFirstByApplicationSlugAndEnvironmentOrderByVersionDesc(String applicationSlug,
                                                                                      String environment);

    boolean existsByApplicationSlug(String applicationSlug);

    List<TechBaseline> findByApplicationSlugOrderByEnvironmentAscVersionAsc(String applicationSlug);

    List<TechBaseline> findAllByOrderByApplicationSlugAscEnvironmentAscVersionAsc();
}
