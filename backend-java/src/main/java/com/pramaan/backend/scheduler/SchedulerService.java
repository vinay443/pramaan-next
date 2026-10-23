package com.pramaan.backend.scheduler;

import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.common.PageResponse;
import com.pramaan.backend.config.PramaanProperties;
import com.pramaan.backend.scheduler.SchedulerDtos.RunRequest;
import com.pramaan.backend.scheduler.SchedulerDtos.RunView;
import com.pramaan.backend.scheduler.domain.ScheduleJob;
import com.pramaan.backend.scheduler.domain.SchedulerRun;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Status;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SchedulerService {

    private final SchedulerRunRepository runs;
    private final SchedulerRunExecutor executor;
    private final ApplicationRepository applications;
    private final Clock clock;
    private final List<String> defaultSources;
    private final boolean dispatch;
    private final int slaSeconds;

    public SchedulerService(SchedulerRunRepository runs, SchedulerRunExecutor executor,
                            ApplicationRepository applications, Clock clock, PramaanProperties props) {
        this.runs = runs;
        this.executor = executor;
        this.applications = applications;
        this.clock = clock;
        this.defaultSources = props.scheduler() != null && props.scheduler().defaultSources() != null
                ? props.scheduler().defaultSources()
                : List.of();
        this.dispatch = props.scheduler() == null || props.scheduler().dispatch();
        this.slaSeconds = props.scheduler() == null ? 60 : props.scheduler().slaSecondsOrDefault();
    }

    /** Create a run and hand it to the async executor. Returns immediately with status PENDING. */
    public RunView trigger(RunRequest req, Trigger trigger) {
        return trigger(req, trigger, null, null, null);
    }

    /** As above, with the acting user (X-Pramaan-User; attribution only). */
    public RunView trigger(RunRequest req, Trigger trigger, String actor) {
        return trigger(req, trigger, null, null, actor);
    }

    /**
     * As above, optionally on behalf of a schedule job (links the run and applies its evidence type).
     * A null {@code actor} means the system: "system:scheduler" for SCHEDULED, otherwise "anonymous".
     */
    public RunView trigger(RunRequest req, Trigger trigger, ScheduleJob job, String actor) {
        return trigger(req, trigger, job, null, actor);
    }

    private RunView trigger(RunRequest req, Trigger trigger, ScheduleJob job, SchedulerRun retryOf, String actor) {
        if (!applications.existsByActiveTrue()) {
            throw ApiException.badRequest(
                    "No applications onboarded — onboard at least one application before running the scheduler.");
        }
        List<String> named = req.applications() == null ? List.of() : req.applications().stream()
                .map(s -> s == null ? "" : s.trim()).filter(s -> !s.isBlank()).distinct().toList();
        List<String> notOnboarded = named.stream()
                .filter(s -> !applications.existsBySlugAndActiveTrue(s)).toList();
        if (!notOnboarded.isEmpty()) {
            throw ApiException.badRequest(notOnboarded.stream()
                    .map(s -> "Application '" + s + "' is not onboarded — onboard it before running the scheduler.")
                    .collect(java.util.stream.Collectors.joining(" ")));
        }
        List<String> sources = req.sources() == null || req.sources().isEmpty()
                ? defaultSources : req.sources();
        if (sources.isEmpty()) {
            throw ApiException.badRequest("no sources given and no default sources configured");
        }
        SchedulerRun run = new SchedulerRun(UUID.randomUUID(), trigger, req.requestedBy(),
                req.applications(), req.frameworks(), sources, clock.instant());
        run.setTriggeredBy(actor != null && !actor.isBlank() ? actor.trim()
                : trigger == Trigger.SCHEDULED ? "system:scheduler" : "anonymous");
        if (job != null) {
            run.attachSchedule(job.getId(), job.getName(), job.getEvidenceType(),
                    job.getFrequency().name(), job.getCreatedBy());
        }
        if (retryOf != null) {
            // A retry keeps the original's schedule link and evidence type.
            if (retryOf.getScheduleId() != null) {
                run.attachSchedule(retryOf.getScheduleId(), retryOf.getScheduleName(), retryOf.getEvidenceType(),
                        retryOf.getScheduleFrequency(), retryOf.getScheduleCreatedBy());
            }
            run.markRetryOf(retryOf.getId());
        }
        runs.save(run);
        if (dispatch) {
            executor.executeAsync(run.getId());
        }
        return view(run);
    }

    public RunView retry(UUID runId) {
        return retry(runId, null);
    }

    public RunView retry(UUID runId, String actor) {
        SchedulerRun previous = runs.findById(runId)
                .orElseThrow(() -> ApiException.notFound("unknown run: " + runId));
        if (previous.getTrigger() == Trigger.BULK) {
            throw ApiException.badRequest("run " + runId + " is a bulk-upload batch; retry it from Bulk Upload "
                    + "by re-submitting the failed files (the originals are not stored until they ingest)");
        }
        if (previous.getStatus() == Status.RUNNING || previous.getStatus() == Status.PENDING) {
            throw ApiException.conflict("run " + runId + " is still " + previous.getStatus());
        }
        // re-collect only the sources that failed; when the run recorded no per-source failure, retry all of them
        List<String> failedSources = failedSources(previous);
        return trigger(new SchedulerDtos.RunRequest(
                splitList(previous.getApplications()),
                splitList(previous.getFrameworks()),
                failedSources.isEmpty() ? splitList(previous.getSources()) : failedSources,
                previous.getRequestedBy()), Trigger.MANUAL, null, previous, actor);
    }

    @Transactional(readOnly = true)
    public RunView get(UUID runId) {
        return runs.findById(runId).map(this::view)
                .orElseThrow(() -> ApiException.notFound("unknown run: " + runId));
    }

    @Transactional(readOnly = true)
    public PageResponse<RunView> list(int page, int size) {
        return list(page, size, null);
    }

    /** {@code trigger} optional: e.g. BULK lists only bulk-upload batches. */
    @Transactional(readOnly = true)
    public PageResponse<RunView> list(int page, int size, Trigger trigger) {
        PageRequest pr = PageRequest.of(Math.max(page, 0), size <= 0 ? 20 : Math.min(size, 200));
        return PageResponse.of((trigger == null ? runs.findAllByOrderByCreatedAtDesc(pr)
                : runs.findByTriggerOrderByCreatedAtDesc(trigger, pr)).map(this::view));
    }

    private RunView view(SchedulerRun r) {
        return RunView.from(r, slaSeconds);
    }

    /** Sources of the run whose summary shows a connectivity failure or at least one failed item. */
    static List<String> failedSources(SchedulerRun run) {
        java.util.regex.Pattern failedCount = java.util.regex.Pattern.compile("failed=([0-9]+)");
        List<String> out = new java.util.ArrayList<>();
        for (String source : splitList(run.getSources())) {
            String summary = run.getSourceSummary().get(source);
            if (summary == null) {
                continue;
            }
            var m = failedCount.matcher(summary);
            boolean itemsFailed = m.find() && Integer.parseInt(m.group(1)) > 0;
            if (summary.contains("connectivity=FAILED") || itemsFailed) {
                out.add(source);
            }
        }
        return out;
    }

    private static List<String> splitList(String csv) {
        return csv == null || csv.isBlank() ? List.of() : List.of(csv.split("\\s*,\\s*"));
    }
}
