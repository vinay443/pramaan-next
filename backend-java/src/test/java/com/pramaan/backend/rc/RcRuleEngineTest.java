package com.pramaan.backend.rc;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.rc.RcAssessment.Result;
import com.pramaan.backend.rc.RcCatalogue.Clause;
import com.pramaan.backend.rc.RcCatalogue.Freshness;
import com.pramaan.backend.rc.RcCatalogue.RequirementDef;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure rule-engine tests: every outcome, including UNABLE_TO_DETERMINE. No Spring context. */
class RcRuleEngineTest {

    private final RcRuleEngine engine = new RcRuleEngine(new ObjectMapper());

    private static RequirementDef equalsRule() {
        return new RequirementDef("d", "DB", "DB", "t", List.of("audit_logging"), null,
                List.of(new Clause("audit_logging", "EQUALS", "ENABLED")), "audit_logging = ENABLED");
    }

    private static RequirementDef scanRule() {
        return new RequirementDef("d", "Scanner", "OS", "t", List.of("scanDate", "unresolvedCriticalFindings"),
                new Freshness("scanDate", 30),
                List.of(new Clause("unresolvedCriticalFindings", "LTE", "0")), "fresh scan, no Critical");
    }

    @Test
    void implementedWhenCriteriaMet() {
        var v = engine.evaluate(equalsRule(), "{\"audit_logging\":\"ENABLED\"}");
        assertThat(v.result()).isEqualTo(Result.IMPLEMENTED);
        assertThat(v.actualValue()).isEqualTo("audit_logging=ENABLED");
    }

    @Test
    void notImplementedWhenCriteriaFail() {
        var v = engine.evaluate(equalsRule(), "{\"audit_logging\":\"DISABLED\"}");
        assertThat(v.result()).isEqualTo(Result.NOT_IMPLEMENTED);
        assertThat(v.reason()).contains("audit_logging = ENABLED").contains("DISABLED");
    }

    @Test
    void insufficientEvidenceWhenRequiredFieldAbsentOrBlank() {
        assertThat(engine.evaluate(equalsRule(), "{\"other\":1}").result()).isEqualTo(Result.INSUFFICIENT_EVIDENCE);
        assertThat(engine.evaluate(equalsRule(), "{\"audit_logging\":\"  \"}").result())
                .isEqualTo(Result.INSUFFICIENT_EVIDENCE);
        assertThat(engine.evaluate(equalsRule(), null).result()).isEqualTo(Result.INSUFFICIENT_EVIDENCE);
    }

    @Test
    void staleScanIsInsufficientEvenWithZeroFindings() {
        var v = engine.evaluate(scanRule(),
                "{\"asOf\":\"2026-10-22\",\"scanDate\":\"2026-07-24\",\"unresolvedCriticalFindings\":0}");
        assertThat(v.result()).isEqualTo(Result.INSUFFICIENT_EVIDENCE);
        assertThat(v.reason()).contains("stale").contains("30 days");
    }

    @Test
    void freshScanWithCriticalFindingsIsNotImplemented() {
        var v = engine.evaluate(scanRule(),
                "{\"asOf\":\"2026-10-22\",\"scanDate\":\"2026-10-17\",\"unresolvedCriticalFindings\":2}");
        assertThat(v.result()).isEqualTo(Result.NOT_IMPLEMENTED);
    }

    @Test
    void freshCleanScanIsImplemented() {
        var v = engine.evaluate(scanRule(),
                "{\"asOf\":\"2026-10-22\",\"scanDate\":\"2026-10-15\",\"unresolvedCriticalFindings\":0}");
        assertThat(v.result()).isEqualTo(Result.IMPLEMENTED);
    }

    @Test
    void unableToDetermineWhenPayloadIsNotJson() {
        assertThat(engine.evaluate(equalsRule(), "<<not json>>").result()).isEqualTo(Result.UNABLE_TO_DETERMINE);
        assertThat(engine.evaluate(equalsRule(), "[1,2]").result()).isEqualTo(Result.UNABLE_TO_DETERMINE);
    }

    @Test
    void unableToDetermineWhenValueNotComparable() {
        var numeric = new RequirementDef("d", "x", "OS", "t", List.of("n"), null,
                List.of(new Clause("n", "LTE", "0")), "n <= 0");
        assertThat(engine.evaluate(numeric, "{\"n\":\"abc\"}").result()).isEqualTo(Result.UNABLE_TO_DETERMINE);
        var badOp = new RequirementDef("d", "x", "OS", "t", List.of("n"), null,
                List.of(new Clause("n", "REGEX", "x")), "n matches x");
        assertThat(engine.evaluate(badOp, "{\"n\":\"abc\"}").result()).isEqualTo(Result.UNABLE_TO_DETERMINE);
        assertThat(engine.evaluate(scanRule(),
                "{\"asOf\":\"2026-10-22\",\"scanDate\":\"yesterday\",\"unresolvedCriticalFindings\":0}").result())
                .isEqualTo(Result.UNABLE_TO_DETERMINE);
    }
}
