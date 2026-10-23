package com.pramaan.backend.evidencequery;

import com.pramaan.backend.application.ApplicationEntity;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.evidence.repo.EvidenceRecordRepository;
import com.pramaan.backend.evidencequery.IntentCatalogue.IntentDef;
import com.pramaan.backend.rc.FrameworkEntity;
import com.pramaan.backend.rc.FrameworkRepository;
import com.pramaan.backend.rc.ReusableControl;
import com.pramaan.backend.rc.ReusableControlRepository;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keyword / slot matching against the real application, framework, reusable-control and source names loaded from
 * the database. No model is involved: an intent is picked from the catalogue by its required slots and keywords,
 * a name that is not recognised is reported, and anything else is "unsupported" with the closest intents.
 */
@Component
public class RuleBasedIntentExtractor implements IntentExtractor {

    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_\\-]*");
    private static final Pattern RC_ID = Pattern.compile("\\bRC-?(\\d{1,3})\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LAST_N_DAYS = Pattern.compile("\\blast (\\d{1,3}) days?\\b");
    private static final Pattern ISO_DATE = Pattern.compile("\\b(\\d{4}-\\d{2}-\\d{2})\\b");
    private static final Set<String> ENVIRONMENTS = Set.of("PROD", "UAT", "DR", "DEV", "TEST", "DEMO");
    private static final Set<String> UNAMBIGUOUS_ENVIRONMENTS = Set.of("UAT", "PROD", "DEMO");
    private static final Set<String> PREPOSITIONS = Set.of("for", "against", "of", "on", "in");
    private static final Set<String> NOT_A_NAME = Set.of("The", "This", "That", "These", "Those", "All", "Any", "Each",
            "Every", "Last", "Our", "My", "Which", "What", "Show", "List", "Month", "Week", "Year", "Today", "Evidence",
            "Controls", "Control", "Applications", "Application", "Frameworks", "Framework");
    /** Verbs that ask for a change; this feature only reads, so these are refused before anything else. */
    private static final Set<String> WRITE_VERBS = Set.of("delete", "remove", "drop", "truncate", "update", "insert",
            "execute", "exec", "run", "alter", "create", "purge", "erase", "wipe", "modify", "overwrite", "approve",
            "reject", "submit");

    private final IntentCatalogue catalogue;
    private final ApplicationRepository applications;
    private final FrameworkRepository frameworks;
    private final ReusableControlRepository controls;
    private final EvidenceRecordRepository records;
    private final Clock clock;

    public RuleBasedIntentExtractor(IntentCatalogue catalogue, ApplicationRepository applications,
                                    FrameworkRepository frameworks, ReusableControlRepository controls,
                                    EvidenceRecordRepository records, Clock clock) {
        this.catalogue = catalogue;
        this.applications = applications;
        this.frameworks = frameworks;
        this.controls = controls;
        this.records = records;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public Extraction extract(String question) {
        String q = question == null ? "" : question.trim();
        Map<String, Object> slots = new LinkedHashMap<>();
        List<String> unknown = new ArrayList<>();

        // names known to the database / catalogue -> the slot they fill
        Map<String, String[]> aliases = new LinkedHashMap<>(); // alias -> {kind, value}
        for (ApplicationEntity a : applications.findAll()) {
            alias(aliases, a.getSlug(), "application", a.getSlug());
            alias(aliases, a.getName(), "application", a.getSlug());
        }
        for (FrameworkEntity f : frameworks.findAllByOrderByDisplayOrderAscCodeAsc()) {
            if (norm(f.getCode()).length() >= 3) {
                alias(aliases, f.getCode(), "framework", f.getCode());
            }
            alias(aliases, f.getLabel(), "framework", f.getCode());
        }
        Set<String> rcIds = new HashSet<>();
        for (ReusableControl rc : controls.findAllByOrderByRcIdAsc()) {
            rcIds.add(rc.getRcId());
            alias(aliases, rc.getName(), "rc", rc.getRcId());
            for (String part : rc.getName().split("/")) {
                alias(aliases, part, "rc", rc.getRcId());
            }
        }
        for (String s : records.distinctSourceSystems()) {
            alias(aliases, s, "source", s);
        }
        alias(aliases, "bulk upload", "source", "BULK_UPLOAD");
        alias(aliases, "SharePoint", "source", "SHAREPOINT");

        // reusable-control ids written as RC-3, RC003, rc-003
        String text = q;
        Matcher rm = RC_ID.matcher(q);
        List<String> rcFound = new ArrayList<>();
        while (rm.find()) {
            String id = "RC-" + String.format("%03d", Integer.parseInt(rm.group(1)));
            if (rcIds.contains(id)) {
                rcFound.add(id);
            } else {
                unknown.add("reusable control " + rm.group().toUpperCase(Locale.ROOT));
            }
        }
        text = rm.reset().replaceAll(" ");

        // n-gram name matching, longest first, each token used once
        List<String> tokens = tokens(text);
        boolean[] used = new boolean[tokens.size()];
        List<String> apps = new ArrayList<>();
        List<String> fws = new ArrayList<>();
        List<String> rcs = new ArrayList<>(rcFound);
        List<String> sources = new ArrayList<>();
        Map<String, Integer> fwPosition = new LinkedHashMap<>();
        for (int n = 4; n >= 1; n--) {
            for (int i = 0; i + n <= tokens.size(); i++) {
                if (anyUsed(used, i, n)) {
                    continue;
                }
                String key = norm(String.join("", tokens.subList(i, i + n)));
                String[] hit = aliases.get(key);
                if (hit == null) {
                    continue;
                }
                for (int k = i; k < i + n; k++) {
                    used[k] = true;
                }
                switch (hit[0]) {
                    case "application" -> addOnce(apps, hit[1]);
                    case "framework" -> {
                        addOnce(fws, hit[1]);
                        fwPosition.putIfAbsent(hit[1], i);
                    }
                    case "rc" -> addOnce(rcs, hit[1]);
                    default -> addOnce(sources, hit[1]);
                }
            }
        }
        fws.sort(Comparator.comparing(fwPosition::get)); // frameworks in the order the question names them
        // a capitalised word after for / against / of / on / in that matches nothing is reported, never guessed at
        for (int i = 1; i < tokens.size(); i++) {
            String t = tokens.get(i);
            if (!used[i] && PREPOSITIONS.contains(tokens.get(i - 1).toLowerCase(Locale.ROOT))
                    && Character.isUpperCase(t.charAt(0)) && !NOT_A_NAME.contains(t)
                    && !ENVIRONMENTS.contains(t.toUpperCase(Locale.ROOT))) {
                unknown.add("name '" + t + "'");
            }
        }

        String lower = " " + q.toLowerCase(Locale.ROOT).replace('_', ' ').replaceAll("[?!.,;:]", " ") + " ";
        List<String> words = tokens(lower).stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();

        if (!apps.isEmpty()) slots.put("application", apps.get(0));
        if (fws.size() >= 2) {
            slots.put("frameworkPair", List.of(fws.get(0), fws.get(1)));
        }
        if (!fws.isEmpty()) slots.put("framework", fws.get(0));
        if (!rcs.isEmpty()) slots.put("rc", rcs.get(0));
        if (!sources.isEmpty()) slots.put("source", sources.get(0));
        // an environment is typed in capitals (UAT, PROD, DR, DEV...); only the unambiguous words may be lower case
        for (String w : tokens(text)) {
            boolean capitals = w.equals(w.toUpperCase(Locale.ROOT));
            if (ENVIRONMENTS.contains(w.toUpperCase(Locale.ROOT))
                    && (capitals || UNAMBIGUOUS_ENVIRONMENTS.contains(w.toUpperCase(Locale.ROOT)))) {
                slots.put("environment", w.toUpperCase(Locale.ROOT));
                break;
            }
        }
        implementationStatus(lower).ifPresent(s -> slots.put("implementationStatus", s));
        auditorStatus(lower).ifPresent(s -> slots.put("auditorStatus", s));
        integrityState(lower).ifPresent(s -> slots.put("integrityState", s));
        period(lower).ifPresent(p -> slots.put("period", p));

        if (words.stream().anyMatch(WRITE_VERBS::contains)) {
            return new Extraction(null, slots, unknown, closest(lower, slots, words),
                    "This assistant only reads governed ECS data; it cannot change, delete or run anything.");
        }
        if (!unknown.isEmpty()) {
            return new Extraction(null, slots, unknown, closest(lower, slots, words),
                    "Not recognised: " + String.join(", ", unknown) + ".");
        }

        List<IntentDef> matches = catalogue.intents().stream()
                .filter(i -> i.requires().stream().allMatch(slots::containsKey))
                .filter(i -> i.forbids().stream().noneMatch(slots::containsKey))
                .filter(i -> i.keywords().isEmpty() || i.keywords().stream().anyMatch(words::contains))
                .toList();
        if (matches.isEmpty()) {
            return new Extraction(null, slots, unknown, closest(lower, slots, words),
                    "That question is not one of the supported question types.");
        }
        int top = matches.stream().mapToInt(IntentDef::priority).max().orElse(0);
        List<IntentDef> best = matches.stream().filter(i -> i.priority() == top).toList();
        if (best.size() > 1) {
            return new Extraction(null, slots, unknown,
                    best.stream().map(i -> candidate(i, slots)).toList(),
                    "The question matches more than one supported question type; please be more specific.");
        }
        return new Extraction(best.get(0).id(), slots, unknown, List.of(), null);
    }

    // ---- slot helpers ---------------------------------------------------------------------------------------

    private static java.util.Optional<String> implementationStatus(String t) {
        if (t.contains(" not implemented ") || t.contains(" non implemented ") || t.contains(" unimplemented ")) {
            return java.util.Optional.of("NOT_IMPLEMENTED");
        }
        if (t.contains(" insufficient evidence ")) return java.util.Optional.of("INSUFFICIENT_EVIDENCE");
        if (t.contains(" unable to determine ")) return java.util.Optional.of("UNABLE_TO_DETERMINE");
        if (t.contains(" implemented ")) return java.util.Optional.of("IMPLEMENTED");
        return java.util.Optional.empty();
    }

    private static java.util.Optional<String> auditorStatus(String t) {
        if (t.contains(" rejected ")) return java.util.Optional.of("REJECTED");
        if (t.contains(" awaiting ") || t.contains(" pending review ") || t.contains(" submitted ")
                || t.contains(" to review ")) {
            return java.util.Optional.of("SUBMITTED");
        }
        if (t.contains(" approved ")) return java.util.Optional.of("APPROVED");
        if (t.contains(" draft ")) return java.util.Optional.of("DRAFT");
        return java.util.Optional.empty();
    }

    private static java.util.Optional<String> integrityState(String t) {
        if (t.contains(" not verified ") || t.contains(" unverified ") || t.contains(" never verified ")
                || t.contains(" never checked ")) {
            return java.util.Optional.of("NOT_VERIFIED");
        }
        if (t.contains(" mismatch ") || t.contains(" tampered ")) return java.util.Optional.of("MISMATCH");
        if (t.contains(" content unavailable ") || t.contains(" unavailable ")) {
            return java.util.Optional.of("CONTENT_UNAVAILABLE");
        }
        return java.util.Optional.empty();
    }

    private java.util.Optional<Period> period(String t) {
        LocalDate today = LocalDate.now(clock.withZone(ZoneOffset.UTC));
        if (t.contains(" this month ")) {
            LocalDate from = today.withDayOfMonth(1);
            return java.util.Optional.of(new Period("this month", from.atStartOfDay().toInstant(ZoneOffset.UTC),
                    from.plusMonths(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        if (t.contains(" last month ")) {
            LocalDate from = today.withDayOfMonth(1).minusMonths(1);
            return java.util.Optional.of(new Period("last month", from.atStartOfDay().toInstant(ZoneOffset.UTC),
                    from.plusMonths(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        Matcher m = LAST_N_DAYS.matcher(t.trim());
        if (m.find()) {
            int n = Integer.parseInt(m.group(1));
            return java.util.Optional.of(new Period("last " + n + " days",
                    today.minusDays(n).atStartOfDay().toInstant(ZoneOffset.UTC),
                    today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        if (t.contains(" today ")) {
            return java.util.Optional.of(new Period("today", today.atStartOfDay().toInstant(ZoneOffset.UTC),
                    today.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        if (t.contains(" this year ")) {
            LocalDate from = today.withDayOfYear(1);
            return java.util.Optional.of(new Period("this year", from.atStartOfDay().toInstant(ZoneOffset.UTC),
                    from.plusYears(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
        }
        Matcher d = ISO_DATE.matcher(t);
        if (d.find()) {
            try {
                LocalDate day = LocalDate.parse(d.group(1));
                return java.util.Optional.of(new Period(day.toString(), day.atStartOfDay().toInstant(ZoneOffset.UTC),
                        day.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC)));
            } catch (RuntimeException ignored) {
                // not a real date: no period slot
            }
        }
        return java.util.Optional.empty();
    }

    // ---- candidates -------------------------------------------------------------------------------------------

    private List<Candidate> closest(String lower, Map<String, Object> slots, List<String> words) {
        return catalogue.intents().stream()
                .sorted(Comparator.comparingInt((IntentDef i) -> -score(i, slots, words)).thenComparing(IntentDef::id))
                .limit(3).map(i -> candidate(i, slots)).toList();
    }

    private static int score(IntentDef i, Map<String, Object> slots, List<String> words) {
        int s = (int) i.requires().stream().filter(slots::containsKey).count() * 2;
        if (i.keywords().stream().anyMatch(words::contains)) s += 1;
        s -= (int) i.forbids().stream().filter(slots::containsKey).count() * 2;
        return s;
    }

    private static Candidate candidate(IntentDef i, Map<String, Object> slots) {
        return new Candidate(i.id(), i.title(), i.requires().stream().filter(r -> !slots.containsKey(r)).toList(),
                i.examples());
    }

    // ---- text helpers -----------------------------------------------------------------------------------------

    private static void alias(Map<String, String[]> map, String name, String kind, String value) {
        String k = norm(name);
        if (!k.isEmpty()) {
            map.putIfAbsent(k, new String[]{kind, value});
        }
    }

    private static void addOnce(List<String> list, String v) {
        if (!list.contains(v)) {
            list.add(v);
        }
    }

    private static boolean anyUsed(boolean[] used, int from, int n) {
        for (int k = from; k < from + n; k++) {
            if (used[k]) return true;
        }
        return false;
    }

    private static List<String> tokens(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = TOKEN.matcher(s);
        while (m.find()) {
            out.add(m.group());
        }
        return out;
    }

    static String norm(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }

    /** Names of everything the extractor can recognise (for "known names" hints). */
    Set<String> knownNames() {
        Set<String> out = new LinkedHashSet<>();
        applications.findAll().forEach(a -> out.add(a.getName()));
        frameworks.findAllByOrderByDisplayOrderAscCodeAsc().forEach(f -> out.add(f.getLabel()));
        return out;
    }
}
