package com.pramaan.backend.integrations.sharepoint;

import com.pramaan.backend.scheduler.RunInProgressException;
import com.pramaan.backend.scheduler.SchedulerDtos.RunRequest;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.SchedulerRunRepository;
import com.pramaan.backend.scheduler.SchedulerService;
import com.pramaan.backend.scheduler.domain.SchedulerRun;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Status;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.stereotype.Service;

/**
 * Starts a SHAREPOINT collection through the existing scheduler (a normal scheduler_run). Same overlap guard as
 * the demo evidence run: a run still PENDING / RUNNING for this source blocks a new one with 409 RUN_IN_PROGRESS
 * (orphans older than 30 minutes are ignored), and check + create happen under one lock.
 */
@Service
public class SharePointRunService {

    private static final Duration ORPHAN_AFTER = Duration.ofMinutes(30);

    private final SchedulerService scheduler;
    private final SchedulerRunRepository runs;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    public SharePointRunService(SchedulerService scheduler, SchedulerRunRepository runs, Clock clock) {
        this.scheduler = scheduler;
        this.runs = runs;
        this.clock = clock;
    }

    /** @throws RunInProgressException when a SHAREPOINT run is already queued or running */
    public RunView trigger(Trigger trigger, String actor) {
        if (!lock.tryLock()) {
            throw new RunInProgressException("SHAREPOINT collection", "");
        }
        try {
            SchedulerRun active = runs.findByStatusIn(List.of(Status.PENDING, Status.RUNNING)).stream()
                    .filter(r -> r.getSources() != null
                            && List.of(r.getSources().split(",")).contains(SharePointIntegration.SOURCE_SYSTEM)
                            && r.getCreatedAt().isAfter(clock.instant().minus(ORPHAN_AFTER)))
                    .findFirst().orElse(null);
            if (active != null) {
                throw new RunInProgressException("SHAREPOINT collection", active.getId().toString());
            }
            return scheduler.trigger(new RunRequest(List.of(), null, List.of(SharePointIntegration.SOURCE_SYSTEM), actor),
                    trigger, actor);
        } finally {
            lock.unlock();
        }
    }
}
