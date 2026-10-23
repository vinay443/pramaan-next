package com.pramaan.backend.rc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MappingRepository extends JpaRepository<FrameworkRcMapping, UUID> {
    Optional<FrameworkRcMapping> findByFrameworkCodeAndRcId(String frameworkCode, String rcId);
    List<FrameworkRcMapping> findByRcIdOrderByFrameworkCodeAsc(String rcId);
    List<FrameworkRcMapping> findByFrameworkCodeOrderByRcIdAsc(String frameworkCode);
}
