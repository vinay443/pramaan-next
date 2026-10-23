package com.pramaan.backend.rc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.rc.RcAssessment.Result;
import com.pramaan.backend.rc.RcCatalogue.Clause;
import com.pramaan.backend.rc.RcCatalogue.RequirementDef;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Deterministic evaluation of one evidence payload against one requirement's expected criteria. Pure: no I/O, no
 * clock (freshness is measured against the payload's own {@code asOf}), never LLM-generated. It knows nothing about
 * demo scenarios or the dashboard, so it is reusable for real evidence later.
 *
 * <p>Order: unreadable payload (UNABLE_TO_DETERMINE) -> required fields present (else INSUFFICIENT_EVIDENCE) ->
 * freshness (stale = INSUFFICIENT_EVIDENCE, unparseable date = UNABLE_TO_DETERMINE) -> criteria (NOT_IMPLEMENTED if
 * any clause fails, UNABLE_TO_DETERMINE if a value cannot be compared) -> IMPLEMENTED.
 */
@Component
public class RcRuleEngine {

    public record Verdict(Result result, String actualValue, String reason) {}

    private final ObjectMapper mapper;

    public RcRuleEngine(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Verdict evaluate(RequirementDef req, String content) {
        String expected = req.expectedText();
        if (content == null || content.isBlank()) {
            return new Verdict(Result.INSUFFICIENT_EVIDENCE, null, "no evidence collected for this requirement");
        }
        JsonNode root;
        try {
            root = mapper.readTree(content);
        } catch (Exception e) {
            return new Verdict(Result.UNABLE_TO_DETERMINE, null,
                    "evidence payload is not parseable as JSON; cannot evaluate: " + expected);
        }
        if (root == null || !root.isObject()) {
            return new Verdict(Result.UNABLE_TO_DETERMINE, null,
                    "evidence payload is not a JSON object; cannot evaluate: " + expected);
        }
        List<String> missing = new ArrayList<>();
        for (String f : req.requiredOrEmpty()) {
            if (blank(root.get(f))) {
                missing.add(f);
            }
        }
        if (!missing.isEmpty()) {
            return new Verdict(Result.INSUFFICIENT_EVIDENCE, "missing: " + String.join(", ", missing),
                    "required field(s) absent from the evidence: " + String.join(", ", missing));
        }
        if (req.freshness() != null) {
            Verdict stale = checkFreshness(req, root);
            if (stale != null) {
                return stale;
            }
        }
        List<String> observed = new ArrayList<>();
        for (Clause c : req.criteriaOrEmpty()) {
            JsonNode node = root.get(c.field());
            if (blank(node)) {
                return new Verdict(Result.INSUFFICIENT_EVIDENCE, "missing: " + c.field(),
                        "field '" + c.field() + "' is absent from the evidence");
            }
            String actual = node.asText();
            String op = c.operator() == null ? "" : c.operator().toUpperCase();
            boolean ok;
            switch (op) {
                case "EQUALS" -> ok = actual.equalsIgnoreCase(c.expected());
                case "GTE", "LTE" -> {
                    BigDecimal a = number(node);
                    BigDecimal e = number(c.expected());
                    if (a == null || e == null) {
                        return new Verdict(Result.UNABLE_TO_DETERMINE, c.field() + "=" + actual,
                                "field '" + c.field() + "' value '" + actual + "' is not numeric; cannot evaluate: "
                                        + expected);
                    }
                    ok = "GTE".equals(op) ? a.compareTo(e) >= 0 : a.compareTo(e) <= 0;
                }
                default -> {
                    return new Verdict(Result.UNABLE_TO_DETERMINE, c.field() + "=" + actual,
                            "unsupported operator '" + c.operator() + "' in rule: " + expected);
                }
            }
            observed.add(c.field() + "=" + actual);
            if (!ok) {
                return new Verdict(Result.NOT_IMPLEMENTED, c.field() + "=" + actual,
                        "criteria not met: expected " + expected + ", observed " + c.field() + "=" + actual);
            }
        }
        return new Verdict(Result.IMPLEMENTED, observed.isEmpty() ? "all required fields present"
                : String.join(", ", observed), "criteria met: " + expected);
    }

    private Verdict checkFreshness(RequirementDef req, JsonNode root) {
        String field = req.freshness().field();
        LocalDate asOf = date(root.get("asOf"));
        LocalDate value = date(root.get(field));
        if (asOf == null || value == null) {
            return new Verdict(Result.UNABLE_TO_DETERMINE, field + "=" + text(root.get(field)),
                    "cannot compare '" + field + "' with asOf: not an ISO date");
        }
        long age = ChronoUnit.DAYS.between(value, asOf);
        if (age > req.freshness().maxAgeDays()) {
            return new Verdict(Result.INSUFFICIENT_EVIDENCE, field + "=" + value,
                    "evidence is stale: " + field + " " + value + " is " + age + " days before " + asOf
                            + " (freshness window " + req.freshness().maxAgeDays() + " days)");
        }
        return null;
    }

    private static boolean blank(JsonNode n) {
        return n == null || n.isNull() || (n.isTextual() && n.asText().isBlank());
    }

    private static String text(JsonNode n) {
        return n == null ? null : n.asText();
    }

    private static LocalDate date(JsonNode n) {
        try {
            return blank(n) ? null : LocalDate.parse(n.asText().trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal number(JsonNode n) {
        return n.isNumber() ? n.decimalValue() : number(n.asText());
    }

    private static BigDecimal number(String s) {
        try {
            return s == null ? null : new BigDecimal(s.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
