package com.pramaan.backend.techprofile;

import com.pramaan.backend.techprofile.TechModels.DriftItemSpec;
import com.pramaan.backend.techprofile.TechModels.DriftType;
import com.pramaan.backend.techprofile.TechModels.TechComponent;
import com.pramaan.backend.util.Hashing;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/** Pure comparison of an observed profile against a baseline. No I/O, deterministic ordering and hash. */
@Component
public class DriftDetector {

    public List<DriftItemSpec> diff(List<TechComponent> baseline, Map<String, String> baselinePlatform,
                                    List<TechComponent> observed, Map<String, String> observedPlatform) {
        Map<String, TechComponent> base = byName(baseline);
        Map<String, TechComponent> obs = byName(observed);
        List<DriftItemSpec> items = new ArrayList<>();
        for (Map.Entry<String, TechComponent> e : obs.entrySet()) {
            TechComponent o = e.getValue();
            TechComponent b = base.get(e.getKey());
            if (b == null) {
                items.add(new DriftItemSpec(DriftType.TECH_ADDED, o.name(), o.role(), null, o.version(),
                        o.name() + " " + o.version() + " is not in the baseline"));
            } else if (!safe(b.version()).equals(safe(o.version()))) {
                items.add(new DriftItemSpec(DriftType.VERSION_CHANGED, o.name(), o.role(), b.version(), o.version(),
                        o.name() + " " + b.version() + " -> " + o.version()));
            }
        }
        for (Map.Entry<String, TechComponent> e : base.entrySet()) {
            if (!obs.containsKey(e.getKey())) {
                TechComponent b = e.getValue();
                items.add(new DriftItemSpec(DriftType.TECH_REMOVED, b.name(), b.role(), b.version(), null,
                        b.name() + " " + b.version() + " is no longer observed"));
            }
        }
        TreeSet<String> platformKeys = new TreeSet<>();
        platformKeys.addAll(baselinePlatform == null ? Map.<String, String>of().keySet() : baselinePlatform.keySet());
        platformKeys.addAll(observedPlatform == null ? Map.<String, String>of().keySet() : observedPlatform.keySet());
        for (String k : platformKeys) {
            String from = baselinePlatform == null ? null : baselinePlatform.get(k);
            String to = observedPlatform == null ? null : observedPlatform.get(k);
            if (!safe(from).equals(safe(to))) {
                items.add(new DriftItemSpec(DriftType.PLATFORM_CHANGED, k, "PLATFORM", from, to,
                        k + " " + (from == null ? "none" : from) + " -> " + (to == null ? "none" : to)));
            }
        }
        items.sort(Comparator.comparing((DriftItemSpec i) -> i.type().name()).thenComparing(DriftItemSpec::technology));
        return items;
    }

    /** Stable hash of the diff: the same differences always hash the same, whatever order they were found in. */
    public String hash(List<DriftItemSpec> items) {
        StringBuilder sb = new StringBuilder();
        items.stream().sorted(Comparator.comparing((DriftItemSpec i) -> i.type().name())
                        .thenComparing(DriftItemSpec::technology))
                .forEach(i -> sb.append(i.type()).append('|').append(i.technology()).append('|')
                        .append(safe(i.from())).append('|').append(safe(i.to())).append('\n'));
        return Hashing.sha256Hex(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, TechComponent> byName(List<TechComponent> components) {
        Map<String, TechComponent> m = new LinkedHashMap<>();
        if (components != null) {
            for (TechComponent c : components) {
                m.putIfAbsent(c.name().trim().toLowerCase(Locale.ROOT), c);
            }
        }
        return m;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
