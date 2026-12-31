package com.pramaan.backend.predefinedquery;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface QueryRunRepository extends JpaRepository<QueryRun, UUID> {

    List<QueryRun> findTop200ByOrderByRunAtDesc();

    List<QueryRun> findTop200ByControlIdOrderByRunAtDesc(String controlId);

    List<QueryRun> findTop200ByEvidenceIdOrderByRunAtDesc(UUID evidenceId);
}
