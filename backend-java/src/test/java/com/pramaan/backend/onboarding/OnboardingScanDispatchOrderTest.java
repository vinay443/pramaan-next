package com.pramaan.backend.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.pramaan.backend.onboarding.OnboardingScanDtos.ScanRequest;
import com.pramaan.backend.onboarding.OnboardingScanDtos.ScanView;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reproduces the ordering defect: the async scan must start only after the transaction that created its row has
 * committed. Deliberately NOT @Transactional (the test itself must not hold the transaction open), with dispatch on and
 * the executor replaced by a mock that records whether the row is visible from a fresh transaction when it is called.
 */
@SpringBootTest(properties = "pramaan.onboarding-scan.dispatch=true")
@ActiveProfiles("test")
class OnboardingScanDispatchOrderTest {

    @Autowired OnboardingScanService service;
    @Autowired OnboardingScanRepository scans;
    @Autowired PlatformTransactionManager tm;
    @MockBean OnboardingScanExecutor executor;

    private UUID createdScan;

    @AfterEach
    void cleanUp() {
        if (createdScan != null) {
            scans.deleteById(createdScan);
        }
    }

    private static ScanRequest request() {
        return new ScanRequest("dispatch-order-app", "Dispatch Order App", "Retail Banking", "HIGH", "owner",
                List.of("Java"), List.of(), List.of(), List.of(), List.of(), List.of(), null, null, "PROD", null,
                null, null, null, null, null, null, "tester");
    }

    @Test
    void theAsyncScanStartsOnlyAfterTheSurroundingTransactionCommitsAndFindsItsRow() {
        AtomicBoolean rowVisibleWhenStarted = new AtomicBoolean();
        doAnswer(inv -> {
            UUID id = inv.getArgument(0);
            rowVisibleWhenStarted.set(new TransactionTemplate(tm).execute(s -> scans.findById(id).isPresent()));
            return null;
        }).when(executor).executeAsync(any(), any());

        ScanView[] view = new ScanView[1];
        new TransactionTemplate(tm).executeWithoutResult(status -> {
            view[0] = service.trigger(request()); // joins this (outer) transaction, like completing a re-onboarding does
            // still inside the outer transaction: nothing may have been dispatched yet
            verify(executor, never()).executeAsync(any(), any());
        });
        createdScan = UUID.fromString(view[0].scanId());

        verify(executor, times(1)).executeAsync(eq(createdScan), any());
        assertThat(rowVisibleWhenStarted).as("scan row visible to the executor when it starts").isTrue();
    }

    @Test
    void withoutAnOuterTransactionTheScanIsStillDispatched() {
        ScanView view = service.trigger(request());
        createdScan = UUID.fromString(view.scanId());
        verify(executor, times(1)).executeAsync(eq(createdScan), any());
    }
}
