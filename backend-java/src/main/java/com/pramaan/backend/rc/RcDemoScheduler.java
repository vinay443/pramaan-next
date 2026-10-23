package com.pramaan.backend.rc;

import com.pramaan.backend.scheduler.RunInProgressException;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically starts the demo evidence collection. Off unless {@code pramaan.demo.evidence.scheduler.enabled=true};
 * the interval is an ISO-8601 duration in {@code pramaan.demo.evidence.scheduler.interval} (default PT15M), applied as
 * a fixed delay after each tick so ticks never stack. A tick that finds a run still in progress is skipped.
 */
@Component
@ConditionalOnProperty(prefix = "pramaan.demo.evidence.scheduler", name = "enabled", havingValue = "true")
public class RcDemoScheduler {

    private static final Logger log = LoggerFactory.getLogger(RcDemoScheduler.class);

    private final RcDemoRunService demo;

    public RcDemoScheduler(RcDemoRunService demo) {
        this.demo = demo;
    }

    @Scheduled(initialDelayString = "${pramaan.demo.evidence.scheduler.initial-delay:PT10S}",
            fixedDelayString = "${pramaan.demo.evidence.scheduler.interval:PT15M}")
    public void tick() {
        try {
            demo.trigger(Trigger.SCHEDULED, "system:rc-demo-scheduler");
        } catch (RunInProgressException e) {
            log.info("RC demo evidence tick skipped: previous run still in progress");
        } catch (RuntimeException e) {
            log.warn("RC demo evidence tick failed: {}", e.toString());
        }
    }
}
