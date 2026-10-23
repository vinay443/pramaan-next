package com.pramaan.backend.evidence;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DRAFT naming convention (unconfirmed): {@code {Application}_{Env}_{RC-ID}_{YYYYMMDD}_{description}.{ext}}.
 * The one shared naming component: the SharePoint library source requires it, bulk upload only reads metadata
 * (environment, RC id, date) from names that follow it and accepts every other name as before. Replace it when the
 * real convention is confirmed.
 */
public final class EvidenceFileNaming {

    public static final String CONVENTION = "{Application}_{Env}_{RC-ID}_{YYYYMMDD}_{description}.{ext}";

    private static final Pattern NAME = Pattern.compile(
            "^([A-Za-z][A-Za-z0-9]*)_([A-Za-z]+)_(RC-\\d{3})_(\\d{8})_(.+)\\.([A-Za-z0-9]+)$");
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private EvidenceFileNaming() {}

    public record Parsed(String applicationToken, String environment, String rcId, LocalDate date,
                         String description, String extension) {}

    /** Parsed name, or a reason it does not follow the convention. */
    public record Result(Parsed parsed, String problem) {
        public boolean ok() {
            return parsed != null;
        }
    }

    public static Result parse(String fileName) {
        Matcher m = NAME.matcher(fileName == null ? "" : fileName);
        if (!m.matches()) {
            return new Result(null, "file name does not match the DRAFT naming convention (unconfirmed) " + CONVENTION);
        }
        LocalDate date;
        try {
            date = LocalDate.parse(m.group(4), DATE);
        } catch (RuntimeException e) {
            return new Result(null, "'" + m.group(4) + "' is not a valid YYYYMMDD date");
        }
        return new Result(new Parsed(m.group(1), m.group(2).toUpperCase(Locale.ROOT), m.group(3), date, m.group(5),
                m.group(6).toLowerCase(Locale.ROOT)), null);
    }

    /** Letters and digits only, lower case: "NetBanking", "Net Banking" and "net-banking" all compare equal. */
    public static String normalize(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT);
    }
}
