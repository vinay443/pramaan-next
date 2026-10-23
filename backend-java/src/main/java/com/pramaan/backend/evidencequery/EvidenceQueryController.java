package com.pramaan.backend.evidencequery;

import com.pramaan.backend.evidencequery.EvidenceQueryDtos.AskRequest;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.AskResponse;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.Example;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Governed, read-only questions over persisted ECS data. Any known persona may ask (see SchedulerAccessPolicy). */
@RestController
@RequestMapping("/api/v1/evidence-query")
public class EvidenceQueryController {

    private final GovernedQueryService service;

    public EvidenceQueryController(GovernedQueryService service) {
        this.service = service;
    }

    @PostMapping("/ask")
    public AskResponse ask(@RequestBody AskRequest request) {
        return service.ask(request == null ? null : request.question());
    }

    @GetMapping("/examples")
    public List<Example> examples() {
        return service.examples();
    }
}
