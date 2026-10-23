package com.pramaan.backend.rc;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReusableControlRepository extends JpaRepository<ReusableControl, UUID> {
    Optional<ReusableControl> findByRcId(String rcId);
    List<ReusableControl> findAllByOrderByRcIdAsc();
}
