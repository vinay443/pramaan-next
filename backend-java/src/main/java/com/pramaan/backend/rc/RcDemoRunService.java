package com.pramaan.backend.rc;

import com.pramaan.backend.rc.RcDtos.DemoRunView;
import com.pramaan.backend.rc.RcDtos.DemoStatus;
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
import java.time.Instant;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/**
 * Starts the demo evidence collection through the existing scheduler ({@link SchedulerService}) so the run is a
 * normal {@code scheduler_run} with the usual status and counts. Overlap guard: a run still PENDING / RUNNING for
 * this source (and not an orphan older than {@link #ORPHAN_AFTER}) blocks a new one with 409 RUN_IN_PROGRESS; the
 * check and the run creation are done under one lock so two simultaneous triggers cannot both pass it.
 */
@Service
public class RcDemoRunService {

    static final Duration ORPHAN_AFTER = Duration.ofMinutes(30);

    private final SchedulerService scheduler;
    private final SchedulerRunRepository runs;
    private final Clock clock;
    private final List<String> applications;
    private final boolean enabled;
    private final String interval;
    private final ReentrantLock lock = new ReentrantLock();

    public RcDemoRunService(SchedulerService scheduler, SchedulerRunRepository runs, Clock clock,
                            @Value("${pramaan.demo.evidence.scheduler.applications:net-banking,mobile-banking,payments}")
                            List<String> applications,
                            @Value("${pramaan.demo.evidence.scheduler.enabled:false}") boolean enabled,
                            @Value("${pramaan.demo.evidence.scheduler.interval:PT15M}") String interval) {
        this.scheduler = scheduler;
        this.runs = runs;
        this.clock = clock;
        this.applications = applications;
        this.enabled = enabled;
        this.interval = interval;
    }

    /** @throws RunInProgressException when a demo run is already queued or running */
    public RunView trigger(Trigger trigger, String actor) {
        if (!lock.tryLock()) {
            throw new RunInProgressException("RC demo evidence", "");
        }
        try {
            SchedulerRun active = activeRun();
            if (active != null) {
                throw new RunInProgressException("RC demo evidence", active.getId().toString());
            }
            return scheduler.trigger(new RunRequest(applications, null, List.of(RcMockIntegration.SOURCE_SYSTEM), actor),
                    trigger, actor);
        } finally {
            lock.unlock();
        }
    }

    private SchedulerRun activeRun() {
        Instant since = clock.instant().minus(ORPHAN_AFTER);
        return runs.findByStatusIn(List.of(Status.PENDING, Status.RUNNING)).stream()
                .filter(r -> usesSource(r) && r.getCreatedAt().isAfter(since))
                .findFirst().orElse(null);
    }

    private static boolean usesSource(SchedulerRun r) {
        return r.getSources() != null && List.of(r.getSources().split(",")).contains(RcMockIntegration.SOURCE_SYSTEM);
    }

    public DemoStatus status() {
        SchedulerRun last = runs.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 50)).stream()
                .filter(RcDemoRunService::usesSource).findFirst().orElse(null);
        DemoRunView view = last == null ? null : new DemoRunView(last.getId().toString(), last.getStatus().name(),
                last.getMessage(), last.getStartedAt(), last.getFinishedAt(), last.getReceived(), last.getIngested(),
                last.getDuplicates(), last.getFailed(), RcCatalogue.DEMO_LABEL);
        return new DemoStatus(enabled, interval, applications, activeRun() != null, view, true, false,
                RcCatalogue.DEMO_LABEL);
    }
}
