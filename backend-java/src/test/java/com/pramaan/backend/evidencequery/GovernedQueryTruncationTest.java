package com.pramaan.backend.evidencequery;

import static org.assertj.core.api.Assertions.assertThat;

import com.pramaan.backend.application.OnboardingService;
import com.pramaan.backend.evidencequery.EvidenceQueryDtos.AskResponse;
import com.pramaan.backend.rc.RcDemoRunService;
import com.pramaan.backend.scheduler.SchedulerRunExecutor;
import com.pramaan.backend.scheduler.domain.SchedulerRun.Trigger;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

/** Row cap: total stays the real count, rows are cut and the answer says so. */
@SpringBootTest(properties = "pramaan.evidence-query.max-rows=4")
@ActiveProfiles("test")
@Transactional
class GovernedQueryTruncationTest {

    @Autowired OnboardingService onboarding;
    @Autowired RcDemoRunService demo;
    @Autowired SchedulerRunExecutor executor;
    @Autowired GovernedQueryService service;

    @Test
    void rowsAreCappedWithTheTrueTotalAndATruncatedFlag() {
        onboarding.apply(false);
        executor.execute(UUID.fromString(demo.trigger(Trigger.MANUAL, "tester").runId()));

        AskResponse r = service.ask("Show evidence collected against DPSC this month");
        assertThat(r.total()).isEqualTo(15);
        assertThat(r.rows()).hasSize(4);
        assertThat(r.truncated()).isTrue();
        assertThat(r.answer()).contains("15 evidence item(s)").contains("Showing the first 4");

        AskResponse small = service.ask("Which Reusable Controls are common across DPSC and PCI DSS?");
        assertThat(small.total()).isEqualTo(5);
        assertThat(small.rows()).hasSize(4);
        assertThat(small.truncated()).isTrue();
    }
}
