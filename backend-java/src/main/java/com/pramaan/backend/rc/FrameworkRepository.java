package com.pramaan.backend.rc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FrameworkRepository extends JpaRepository<FrameworkEntity, UUID> {
    Optional<FrameworkEntity> findByCode(String code);
    List<FrameworkEntity> findAllByOrderByDisplayOrderAscCodeAsc();
}
