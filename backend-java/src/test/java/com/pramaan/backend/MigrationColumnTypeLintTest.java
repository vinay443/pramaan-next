package com.pramaan.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * The test profile builds its schema from the entities on H2 and skips Flyway, so a migration that disagrees with an
 * entity only shows up on a real PostgreSQL (ddl-auto=validate). The project has no PostgreSQL test container, so this
 * guards the one class of mismatch that has already bitten us: a fixed-width CHAR(n) column (bpchar) that no later
 * migration converts to VARCHAR, while every entity maps such columns as plain Strings (VARCHAR).
 */
class MigrationColumnTypeLintTest {

    private static final Path MIGRATIONS = Path.of("src/main/resources/db/migration");
    private static final Pattern CHAR_COLUMN = Pattern.compile("(\\w+)\\s+CHAR\\s*\\(\\d+\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TO_VARCHAR = Pattern.compile(
            "ALTER\\s+TABLE\\s+(\\w+)\\s+ALTER\\s+COLUMN\\s+(\\w+)\\s+TYPE\\s+VARCHAR", Pattern.CASE_INSENSITIVE);
    private static final Pattern CREATE_TABLE = Pattern.compile("CREATE\\s+TABLE\\s+(\\w+)\\s*\\(", Pattern.CASE_INSENSITIVE);

    private static int version(Path p) {
        String n = p.getFileName().toString();
        return Integer.parseInt(n.substring(1, n.indexOf("__")));
    }

    private static String withoutComments(String sql) {
        return sql.replaceAll("--[^\\n]*", "");
    }

    @Test
    void noCharColumnSurvivesTheMigrations() throws IOException {
        List<Path> files;
        try (Stream<Path> s = Files.list(MIGRATIONS)) {
            files = s.filter(p -> p.getFileName().toString().matches("V\\d+__.*\\.sql"))
                    .sorted(Comparator.comparingInt(MigrationColumnTypeLintTest::version)).toList();
        }
        assertThat(files).isNotEmpty();
        Set<String> charColumns = new LinkedHashSet<>();
        for (Path f : files) {
            String sql = withoutComments(Files.readString(f));
            String table = null;
            Matcher t = CREATE_TABLE.matcher(sql);
            while (t.find()) {
                table = t.group(1).toLowerCase();
                int end = sql.indexOf(");", t.end());
                String body = sql.substring(t.end(), end < 0 ? sql.length() : end);
                Matcher c = CHAR_COLUMN.matcher(body);
                while (c.find()) {
                    charColumns.add(table + "." + c.group(1).toLowerCase());
                }
            }
            Matcher a = TO_VARCHAR.matcher(sql);
            while (a.find()) {
                charColumns.remove(a.group(1).toLowerCase() + "." + a.group(2).toLowerCase());
            }
        }
        List<String> left = new ArrayList<>(charColumns);
        assertThat(left).as("CHAR(n) columns never converted to VARCHAR (Hibernate validate expects varchar)").isEmpty();
    }
}
