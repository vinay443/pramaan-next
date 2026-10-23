package com.pramaan.backend.techprofile;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Startup backfill: gives every active application without a baseline its v1. Idempotent. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@ConditionalOnProperty(prefix = "pramaan.tech-profile", name = "backfill-enabled", havingValue = "true", matchIfMissing = true)
public class TechBaselineBackfillRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TechBaselineBackfillRunner.class);

    private final TechnologyBaselineService baselines;

    public TechBaselineBackfillRunner(TechnologyBaselineService baselines) {
        this.baselines = baselines;
    }

    @Override
    public void run(ApplicationArguments args) {
        int created = baselines.backfill();
        if (created > 0) {
            log.info("technology baseline backfill: {} application(s) got baseline v1", created);
        }
    }
}
