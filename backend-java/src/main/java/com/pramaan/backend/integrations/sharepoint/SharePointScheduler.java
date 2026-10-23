package com.pramaan.backend.integrations.sharepoint;

import com.pramaan.backend.scheduler.RunInProgressException;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodic SHAREPOINT collection. Off unless {@code pramaan.sharepoint.enabled=true}; the interval is an ISO-8601
 * duration in {@code pramaan.sharepoint.interval} (default PT15M) used as a fixed delay, so ticks never stack.
 * A tick that finds a run in progress is skipped. Per-environment: set both in that environment's config.
 */
@Component
@ConditionalOnProperty(prefix = "pramaan.sharepoint", name = "enabled", havingValue = "true")
public class SharePointScheduler {

    private static final Logger log = LoggerFactory.getLogger(SharePointScheduler.class);

    private final SharePointRunService runs;

    public SharePointScheduler(SharePointRunService runs) {
        this.runs = runs;
    }

    @Scheduled(initialDelayString = "${pramaan.sharepoint.initial-delay:PT10S}",
            fixedDelayString = "${pramaan.sharepoint.interval:PT15M}")
    public void tick() {
        try {
            runs.trigger(Trigger.SCHEDULED, "system:sharepoint-scheduler");
        } catch (RunInProgressException e) {
            log.info("SharePoint tick skipped: previous run still in progress");
        } catch (RuntimeException e) {
            log.warn("SharePoint tick failed: {}", e.toString());
        }
    }
}
