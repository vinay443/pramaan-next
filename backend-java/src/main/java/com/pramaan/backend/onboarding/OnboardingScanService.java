package com.pramaan.backend.onboarding;

import com.pramaan.backend.common.ApiException;
import com.pramaan.backend.onboarding.OnboardingScanDtos.ScanRequest;
import com.pramaan.backend.onboarding.OnboardingScanDtos.ScanView;
import com.pramaan.backend.onboarding.domain.OnboardingScan;
import java.time.Clock;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Starts and polls onboarding scans (the staged-progress-modal backend). */
@Service
public class OnboardingScanService {

    private final OnboardingScanRepository scans;
    private final OnboardingScanExecutor executor;
    private final Clock clock;
    private final boolean dispatch;

    public OnboardingScanService(OnboardingScanRepository scans, OnboardingScanExecutor executor, Clock clock,
                                 @Value("${pramaan.onboarding-scan.dispatch:true}") boolean dispatch) {
        this.scans = scans;
        this.executor = executor;
        this.clock = clock;
        this.dispatch = dispatch;
    }

    /** Create a scan and hand it to the async executor. Returns immediately with status PENDING. */
    @Transactional
    public ScanView trigger(ScanRequest req) {
        OnboardingScan scan = new OnboardingScan(UUID.randomUUID(), req.slug(), req.requestedBy(),
                req.frameworks(), req.sources(), clock.instant());
        scans.save(scan);
        if (dispatch) {
            // The async executor reads the scan row in its own transaction, so it may only start once this one has
            // committed. Inside a larger transaction (e.g. completing a technology re-onboarding) a direct call ran
            // before the commit and failed with NoSuchElementException.
            runAfterCommit(() -> executor.executeAsync(scan.getId(), req));
        }
        return ScanView.from(scan);
    }

    private static void runAfterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    @Transactional(readOnly = true)
    public ScanView get(UUID scanId) {
        return scans.findById(scanId).map(ScanView::from)
                .orElseThrow(() -> ApiException.notFound("unknown onboarding scan: " + scanId));
    }
}
