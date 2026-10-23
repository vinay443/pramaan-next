package com.pramaan.backend.rc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Seeds the framework / RC reference data on every start (idempotent). Off with {@code pramaan.rc.seed-enabled=false}. */
@Component
@ConditionalOnProperty(prefix = "pramaan.rc", name = "seed-enabled", havingValue = "true", matchIfMissing = true)
public class RcSeedRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RcSeedRunner.class);

    private final RcSeedService seeder;

    public RcSeedRunner(RcSeedService seeder) {
        this.seeder = seeder;
    }

    @Override
    public void run(ApplicationArguments args) {
        seeder.seed();
        log.info("RC reference data seeded (DEMO mappings, pending internal validation)");
    }
}
