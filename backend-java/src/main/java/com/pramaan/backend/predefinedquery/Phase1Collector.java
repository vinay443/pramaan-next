package com.pramaan.backend.predefinedquery;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pramaan.backend.evidence.BulkUploadService;
import org.springframework.jdbc.core.JdbcTemplate;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Collects the strict controls ({@link PredefinedQuery#check}). It only ever returns output really observed on
 * the bound asset: anything else (not LIVE, no asset, invalid parameter, error, timeout, empty or unexpected
 * output) throws {@link CollectionFailedException}. There is no simulated fallback. NO / off / Disabled are
 * successful collections.
 */
class Phase1Collector {

    static class CollectionFailedException extends RuntimeException {
        CollectionFailedException(String message) {
            super(message);
        }
    }

    record CommandResult(int exit, String stdout, String stderr) {}

    private record Observation(String value, String raw, Map<String, String> parameters) {}

    private static final Pattern TABLESPACE = Pattern.compile("[A-Z][A-Z0-9_$#]{0,127}");
    private static final Pattern POLICY = Pattern.compile("[A-Za-z][A-Za-z0-9_$#]{0,127}");
    private static final Pattern CERT_PATH = Pattern.compile("/(?:[A-Za-z0-9_-][A-Za-z0-9._-]*/)*"
            + "[A-Za-z0-9_-][A-Za-z0-9._-]*\\.(?:pem|crt|cer)");
    private static final Pattern SSHD_CONTEXT = Pattern.compile(
            "(?:user|host|addr|laddr|lport|rdomain)=[A-Za-z0-9._:-]+(?:,(?:user|host|addr|laddr|lport|rdomain)=[A-Za-z0-9._:-]+)*");
    private static final Pattern CLUSTER = Pattern.compile("[A-Za-z](?!.*--)[A-Za-z0-9-]{0,62}(?<!-)");
    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9](?:[-a-z0-9]{0,61}[a-z0-9])?");
    private static final Pattern ROUTE = Pattern.compile("[a-z0-9](?:[-a-z0-9.]{0,251}[a-z0-9])?");
    private static final Pattern ONTAP_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_.-]{0,202}");
    private static final Pattern NOT_AFTER = Pattern.compile(
            "notAfter=[A-Z][a-z]{2} [ \\d]\\d \\d{2}:\\d{2}:\\d{2} \\d{4} GMT");
    private static final int SQL_TIMEOUT_SECONDS = 10;

    private final boolean live;
    private final Phase1Properties props;
    private final JdbcTemplate postgres;
    private final JdbcTemplate oracle;
    private final JdbcTemplate yugabyte;
    private final JdbcTemplate mysql;
    private final Function<String, CommandResult> linux;
    private final Function<String, CommandResult> linux8;
    private final Function<String, CommandResult> ontap;
    private final Function<List<String>, CommandResult> cli;
    private final ObjectMapper mapper = new ObjectMapper();

    Phase1Collector(boolean live, Phase1Properties props, JdbcTemplate postgres, JdbcTemplate oracle,
                    JdbcTemplate yugabyte, JdbcTemplate mysql, Function<String, CommandResult> linux,
                    Function<String, CommandResult> linux8, Function<String, CommandResult> ontap, Function<List<String>, CommandResult> cli) {
        this.live = live;
        this.props = props;
        this.postgres = postgres;
        this.oracle = oracle;
        this.yugabyte = yugabyte;
        this.mysql = mysql;
        this.linux = linux;
        this.linux8 = linux8;
        this.ontap = ontap;
        this.cli = cli;
    }

    /** Cheap configuration check for the catalogue listing - no I/O. */
    boolean ready(PredefinedQuery q) {
        try {
            requireBinding(q);
            return true;
        } catch (CollectionFailedException ex) {
            return false;
        }
    }

    PredefinedQueryExecutor.Output collect(PredefinedQuery q, String applicationSlug, Instant asOf) {
        String assetId = requireBinding(q);
        Observation seen;
        try {
            seen = observe(q);
        } catch (CollectionFailedException ex) {
            if (ex.getMessage().startsWith("SSH to ")) {
                throw unreachable(assetId, ex);
            }
            throw ex;
        } catch (org.springframework.jdbc.CannotGetJdbcConnectionException ex) {
            throw unreachable(assetId, ex);
        } catch (RuntimeException ex) {
            throw new CollectionFailedException(ex.getMessage());
        }
        return output(q, applicationSlug, assetId, asOf, seen);
    }

    private static CollectionFailedException unreachable(String assetId, RuntimeException ex) {
        return new CollectionFailedException("cannot connect to asset " + assetId
                + " (is it running and healthy?): " + ex.getMessage());
    }

    private static boolean rhel8(PredefinedQuery q) {
        return q.technology() != null && q.technology().startsWith("Red Hat Enterprise Linux 8");
    }

    private static String target(PredefinedQuery q) {
        String check = q.check();
        return switch (check) {
            case "PG_SSL" -> "postgres";
            case "YB_SSL", "YB_SESSION_SSL" -> "yugabyte";
            case "MYSQL_SECURE_TRANSPORT", "MYSQL_SESSION_CIPHER" -> "aurora-mysql";
            case "ORACLE_TABLESPACE_ENCRYPTION", "ORACLE_AUDIT_POLICY", "ORACLE_AUDIT_TRAIL" -> "oracle";
            case "CERT_EXPIRY", "SSHD_ROOT_LOGIN", "SSHD_PASSWORD_AUTH", "SELINUX", "AUDITD", "FIREWALLD",
                    "NTP_SYNC" -> rhel8(q) ? "linux-rhel8" : "linux";
            case "ONTAP_VOLUME_ENCRYPTION" -> "ontap";
            case "AWS_STORAGE_ENCRYPTION" -> "aws";
            case "ROUTE_TLS" -> "openshift";
            default -> throw new CollectionFailedException("no collector for check " + check);
        };
    }

    /** Mode, environment, asset and parameters; returns the asset id. */
    private String requireBinding(PredefinedQuery q) {
        if (!live) {
            throw new CollectionFailedException("live collection is off (pramaan.phase1.enabled)");
        }
        if (!BulkUploadService.ENVIRONMENTS.contains(props.getEnvironment())) {
            throw new CollectionFailedException("pramaan.phase1.environment must be one of "
                    + BulkUploadService.ENVIRONMENTS);
        }
        String target = target(q);
        String asset = props.getAssets().get(target);
        if (asset == null || asset.isBlank()) {
            throw new CollectionFailedException("no asset bound: pramaan.phase1.assets." + target
                    + " (there is no local container for it)");
        }
        String running = props.getRunningContainers();
        if (!running.isBlank() && !List.of(running.split(",")).contains(asset)) {
            throw new CollectionFailedException("container " + asset + " is not running: start.sh option D starts "
                    + "it, unless the Podman machine has too little memory for it");
        }
        switch (q.check()) {
            case "ORACLE_TABLESPACE_ENCRYPTION" -> param("tablespace", props.getTablespace(), TABLESPACE);
            case "ORACLE_AUDIT_POLICY" -> param("audit-policy", props.getAuditPolicy(), POLICY);
            case "CERT_EXPIRY" -> param("certificate-path", props.getCertificatePath(), CERT_PATH);
            case "SSHD_ROOT_LOGIN", "SSHD_PASSWORD_AUTH" -> {
                if (!props.getSshdContext().isBlank()) {
                    param("sshd-context", props.getSshdContext(), SSHD_CONTEXT);
                }
            }
            case "AWS_STORAGE_ENCRYPTION" -> param("aws-cluster", props.getAwsCluster(), CLUSTER);
            case "ROUTE_TLS" -> {
                param("namespace", props.getNamespace(), NAMESPACE);
                param("route", props.getRoute(), ROUTE);
            }
            case "ONTAP_VOLUME_ENCRYPTION" -> {
                if (props.getOntap().getHost().isBlank()) {
                    throw new CollectionFailedException("pramaan.phase1.ontap.host is not configured");
                }
                param("ontap.svm", props.getOntap().getSvm(), ONTAP_NAME);
                param("ontap.volume", props.getOntap().getVolume(), ONTAP_NAME);
            }
            default -> {
            }
        }
        return asset;
    }

    private static String param(String name, String value, Pattern allowed) {
        if (value == null || !allowed.matcher(value).matches()) {
            throw new CollectionFailedException("parameter pramaan.phase1." + name + " is missing or invalid");
        }
        return value;
    }

    private Observation observe(PredefinedQuery q) {
        return switch (q.check()) {
            case "PG_SSL" -> sql(postgres, "SHOW ssl", "ssl", Set.of("on", "off"));
            case "YB_SSL" -> sql(yugabyte, "SHOW ssl", "ssl", Set.of("on", "off"));
            case "YB_SESSION_SSL" -> sql(yugabyte, "SELECT ssl FROM pg_stat_ssl WHERE pid = pg_backend_pid()",
                    "ssl", Set.of("true", "false"));
            case "MYSQL_SECURE_TRANSPORT" -> sql(mysql, "SHOW VARIABLES LIKE 'require_secure_transport'",
                    "Value", Set.of("ON", "OFF"));
            case "MYSQL_SESSION_CIPHER" -> sessionCipher();
            case "ORACLE_TABLESPACE_ENCRYPTION" -> oracleSql(
                    "SELECT tablespace_name, encrypted FROM dba_tablespaces WHERE tablespace_name = ?",
                    "encrypted", Set.of("YES", "NO"), "ts", props.getTablespace());
            case "ORACLE_AUDIT_POLICY" -> oracleSql("SELECT CASE WHEN EXISTS (SELECT 1 FROM "
                    + "audit_unified_enabled_policies WHERE policy_name = ?) THEN 'YES' ELSE 'NO' END "
                    + "AS policy_enabled FROM dual", "policy_enabled", Set.of("YES", "NO"),
                    "policy", props.getAuditPolicy());
            case "ORACLE_AUDIT_TRAIL" -> sql(oracle,
                    "SELECT name, value FROM v$parameter WHERE name = 'audit_trail'", "value", null);
            case "CERT_EXPIRY" -> certificate();
            case "SSHD_ROOT_LOGIN" -> sshd(q, "permitrootlogin",
                    Set.of("no", "yes", "prohibit-password", "without-password", "forced-commands-only"));
            case "SSHD_PASSWORD_AUTH" -> sshd(q, "passwordauthentication", Set.of("yes", "no"));
            case "SELINUX" -> shell(q, "getenforce", Set.of("Enforcing", "Permissive", "Disabled"), Set.of(0));
            case "AUDITD" -> shell(q, "systemctl is-active auditd",
                    Set.of("active", "inactive", "failed"), Set.of(0, 3));
            case "FIREWALLD" -> shell(q, "systemctl is-active firewalld",
                    Set.of("active", "inactive", "failed"), Set.of(0, 3));
            case "NTP_SYNC" -> shell(q, "timedatectl show -p NTPSynchronized --value",
                    Set.of("yes", "no"), Set.of(0));
            case "ONTAP_VOLUME_ENCRYPTION" -> ontapVolume();
            case "AWS_STORAGE_ENCRYPTION" -> awsStorage();
            case "ROUTE_TLS" -> routeTls();
            default -> throw new CollectionFailedException("no collector for check " + q.check());
        };
    }

    // ---- SQL ---------------------------------------------------------------

    private static Map<String, Object> singleRow(JdbcTemplate jdbc, String sql, Object... args) {
        if (jdbc == null) {
            throw new CollectionFailedException("the application database is not PostgreSQL "
                    + "(start.sh option R uses H2): use option D or L");
        }
        List<Map<String, Object>> rows = jdbc.query(con -> {
            var statement = con.prepareStatement(sql);
            statement.setQueryTimeout(SQL_TIMEOUT_SECONDS);
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement;
        }, new org.springframework.jdbc.core.ColumnMapRowMapper());
        if (rows.size() != 1) {
            throw new CollectionFailedException("expected one row, got " + rows.size()
                    + (rows.isEmpty() ? " (absent is unknown)" : ""));
        }
        return rows.get(0);
    }

    /** {@code allowed == null}: any non-blank value. Booleans and Postgres t/f are reported as true/false. */
    private static String column(Map<String, Object> row, String name, Set<String> allowed) {
        Object raw = row.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        String value = raw == null ? "" : raw.toString().trim();
        if (value.isEmpty() || (allowed != null && !allowed.contains(value))) {
            throw new CollectionFailedException("unexpected " + name + " value: '" + value + "'");
        }
        return value;
    }

    private static Observation sql(JdbcTemplate jdbc, String sql, String column, Set<String> allowed) {
        Map<String, Object> row = singleRow(jdbc, sql);
        return new Observation(column(row, column, allowed), row.toString(), Map.of());
    }

    private Observation oracleSql(String sql, String column, Set<String> allowed, String name, String value) {
        Map<String, Object> row = singleRow(oracle, sql, value);
        return new Observation(column(row, column, allowed), row.toString(), Map.of(name, value));
    }

    private Observation sessionCipher() {
        Map<String, Object> row = singleRow(mysql, "SHOW SESSION STATUS LIKE 'Ssl_cipher'");
        Object cipher = row.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase("Value"))
                .map(Map.Entry::getValue).findFirst()
                .orElseThrow(() -> new CollectionFailedException("Ssl_cipher value missing"));
        String value = cipher == null ? "" : cipher.toString().trim();
        // an empty cipher is the observation "this session is not encrypted"
        return new Observation(value.isEmpty() ? "empty" : value, row.toString(), Map.of());
    }

    // ---- shell / CLI --------------------------------------------------------

    private static String stdout(CommandResult result, Set<Integer> exits) {
        if (!exits.contains(result.exit())) {
            String err = result.stderr() == null ? "" : result.stderr().strip();
            throw new CollectionFailedException("command exited " + result.exit()
                    + (err.isEmpty() ? "" : ": " + err.substring(0, Math.min(err.length(), 300))));
        }
        String out = result.stdout() == null ? "" : result.stdout().strip();
        if (out.isEmpty()) {
            throw new CollectionFailedException("empty output");
        }
        return out;
    }

    private static String expect(String value, Set<String> allowed) {
        if (!allowed.contains(value)) {
            throw new CollectionFailedException("unexpected output: '"
                    + value.substring(0, Math.min(value.length(), 200)) + "'");
        }
        return value;
    }

    private Function<String, CommandResult> host(PredefinedQuery q) {
        return rhel8(q) ? linux8 : linux;
    }

    /** An RHEL 8 / 9 control must run on that major version, or the evidence would describe the wrong baseline. */
    private void requireRhelVersion(PredefinedQuery q) {
        if (q.technology() == null || !q.technology().startsWith("Red Hat Enterprise Linux")) {
            return;
        }
        String major = q.technology().contains("9.x") ? "9" : "8";
        String release = stdout(host(q).apply("cat /etc/os-release"), Set.of(0));
        boolean matches = release.lines().anyMatch(l -> l.equals("ID=\"rhel\""))
                && release.lines().anyMatch(l -> l.startsWith("VERSION_ID=\"" + major + "."));
        if (!matches) {
            throw new CollectionFailedException("bound asset is not RHEL " + major);
        }
    }

    private Observation shell(PredefinedQuery q, String command, Set<String> allowed, Set<Integer> exits) {
        requireRhelVersion(q);
        String value = expect(stdout(host(q).apply(command), exits), allowed);
        return new Observation(value, value, Map.of());
    }

    private Observation sshd(PredefinedQuery q, String keyword, Set<String> allowed) {
        requireRhelVersion(q);
        String context = props.getSshdContext();
        String command = context.isBlank() ? "sshd -T" : "sshd -T -C " + context;
        List<String> lines = stdout(host(q).apply(command), Set.of(0)).lines()
                .filter(l -> l.startsWith(keyword + " ")).toList();
        if (lines.size() != 1) {
            throw new CollectionFailedException("sshd -T did not report exactly one " + keyword + " line");
        }
        String value = expect(lines.get(0).substring(keyword.length() + 1).strip(), allowed);
        // only the one setting is retained, never the whole configuration dump
        return new Observation(value, lines.get(0), context.isBlank() ? Map.of() : Map.of("context", context));
    }

    private Observation certificate() {
        String path = props.getCertificatePath(); // validated: no quotes, spaces or ".." segments
        String out = stdout(linux.apply("openssl x509 -in '" + path + "' -noout -enddate"), Set.of(0));
        if (!NOT_AFTER.matcher(out).matches()) {
            throw new CollectionFailedException("unexpected openssl output");
        }
        return new Observation(out, out, Map.of("certificate", path));
    }

    private Observation ontapVolume() {
        String svm = props.getOntap().getSvm();
        String volume = props.getOntap().getVolume();
        String out = stdout(ontap.apply("volume show -vserver " + svm + " -volume " + volume
                + " -fields encryption-state"), Set.of(0));
        for (String line : out.lines().map(String::strip).toList()) {
            String[] cells = line.split("\\s+");
            if (cells.length == 3 && cells[0].equals(svm) && cells[1].equals(volume)
                    && cells[2].matches("[a-z][a-z-]*")) {
                return new Observation(cells[2], line, Map.of("svm", svm, "volume", volume));
            }
        }
        throw new CollectionFailedException("volume " + svm + "/" + volume + " not found in output");
    }

    private Observation awsStorage() {
        String cluster = props.getAwsCluster();
        String value = expect(stdout(cli.apply(List.of("aws", "rds", "describe-db-clusters",
                "--db-cluster-identifier", cluster, "--query", "DBClusters[0].StorageEncrypted",
                "--output", "json")), Set.of(0)), Set.of("true", "false"));
        return new Observation(value, value, Map.of("cluster", cluster));
    }

    private Observation routeTls() {
        String namespace = props.getNamespace();
        String route = props.getRoute();
        // the route name is selected too, so "route without TLS" differs from "nothing returned"
        String out = stdout(cli.apply(List.of("oc", "-n", namespace, "get", "route", route, "-o",
                "jsonpath={.metadata.name}:{.spec.tls.termination}")), Set.of(0));
        if (!out.startsWith(route + ":")) {
            throw new CollectionFailedException("unexpected oc output");
        }
        String termination = out.substring(route.length() + 1);
        String value = termination.isEmpty() ? "absent"
                : expect(termination, Set.of("edge", "reencrypt", "passthrough"));
        return new Observation(value, out, Map.of("namespace", namespace, "route", route));
    }

    /** Runs an installed CLI without a shell; output goes through files so a hung process can be timed out. */
    static CommandResult runProcess(List<String> argv) {
        File out = null;
        File err = null;
        try {
            out = File.createTempFile("pq-out", ".txt");
            err = File.createTempFile("pq-err", ".txt");
            Process process = new ProcessBuilder(new ArrayList<>(argv))
                    .redirectOutput(out).redirectError(err).start();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                throw new CollectionFailedException(argv.get(0) + " timed out");
            }
            return new CommandResult(process.exitValue(),
                    Files.readString(out.toPath()), Files.readString(err.toPath()));
        } catch (IOException ex) {
            throw new CollectionFailedException(argv.get(0) + " is not available: " + ex.getMessage());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CollectionFailedException("interrupted");
        } finally {
            if (out != null) {
                out.delete();
            }
            if (err != null) {
                err.delete();
            }
        }
    }

    // ---- evidence -----------------------------------------------------------

    private PredefinedQueryExecutor.Output output(PredefinedQuery q, String applicationSlug, String assetId,
                                                  Instant asOf, Observation seen) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("collector", "predefined-query");
        body.put("controlId", q.controlId());
        body.put("controlVersion", q.version());
        body.put("controlName", q.controlName());
        body.put("controlFamily", q.controlFamily());
        body.put("technology", q.technology());
        body.put("application", applicationSlug);
        body.put("environment", props.getEnvironment());
        body.put("assetId", assetId);
        body.put("collectionStatus", "SUCCESS");
        body.put("assessment", "Awaiting Review");
        body.put("command", q.command());
        body.put("parameters", seen.parameters());
        body.put("value", seen.value());
        body.put("output", seen.raw());

        String content;
        try {
            content = mapper.writeValueAsString(body);
        } catch (IOException ex) {
            throw new CollectionFailedException("could not serialise the result: " + ex.getMessage());
        }

        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("live", "true");
        metadata.put("executionMode", "LIVE");
        metadata.put("collector", "predefined-query");
        metadata.put("technology", q.technology());
        metadata.put("controlFamily", q.controlFamily());
        metadata.put("controlVersion", q.version());
        metadata.put("environment", props.getEnvironment());
        metadata.put("assetId", assetId);
        metadata.put("collectionStatus", "SUCCESS");
        metadata.put("digest.short", com.pramaan.backend.util.Hashing
                .sha256Hex(content.getBytes(StandardCharsets.UTF_8)).substring(0, 12));

        Map<String, String> tags = new LinkedHashMap<>();
        tags.put("technology", q.technology() == null ? "unknown"
                : q.technology().toLowerCase(Locale.ROOT));
        tags.put("collectionMethod", "predefined-query");
        tags.put("evidenceType", q.evidenceType() == null ? "query-output" : q.evidenceType());
        tags.put("controlFamily", q.controlFamily() == null ? "" : q.controlFamily());
        tags.put("agent", "PREDEFINED_QUERY");
        tags.put("environment", props.getEnvironment());
        tags.put("assetId", assetId);
        tags.put("controlVersion", q.version());
        tags.put("live", "true");
        tags.put("executionMode", "LIVE");

        return new PredefinedQueryExecutor.Output(content, "application/json", metadata, tags);
    }
}
