package com.pramaan.backend.predefinedquery;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Strict collection: only real, expected output is returned; everything else is Collection failed. */
class Phase1CollectorTest {

    private static final Instant NOW = Instant.parse("2026-12-30T10:00:00Z");
    private static final String RHEL9 = "ID=\"rhel\"\nVERSION_ID=\"9.6\"\n";

    private static PredefinedQuery control(String technology, String check) {
        return new PredefinedQuery("T-1", technology, "name", "cmd", List.of(), "Command Output", false,
                "Configuration Required", "family", "2.0", check);
    }

    private static Phase1Properties bound() {
        Phase1Properties p = new Phase1Properties();
        p.setEnvironment("DEV");
        p.setAssets(new HashMap<>(Map.of("linux", "host-1", "linux-rhel8", "host-8", "openshift", "cluster-1", "aws", "acct-1",
                "oracle", "db-1")));
        p.setCertificatePath("/etc/pki/pramaan/test-public.pem");
        p.setNamespace("payments");
        p.setRoute("api");
        p.setAwsCluster("pay-cluster");
        return p;
    }

    private static Phase1Collector collector(boolean live, Phase1Properties p,
                                             Function<String, Phase1Collector.CommandResult> linux,
                                             Function<List<String>, Phase1Collector.CommandResult> cli) {
        return new Phase1Collector(live, p, null, null, null, null, linux, linux, linux, cli);
    }

    private static Function<String, Phase1Collector.CommandResult> linux(int exit, String out) {
        return cmd -> new Phase1Collector.CommandResult(
                cmd.startsWith("cat ") ? 0 : exit, cmd.startsWith("cat ") ? RHEL9 : out, "boom");
    }

    @ParameterizedTest
    @CsvSource({
            "SELINUX, 0, Disabled, Disabled",
            "AUDITD, 3, inactive, inactive",
            "FIREWALLD, 3, failed, failed",
            "NTP_SYNC, 0, no, no",
            "SSHD_ROOT_LOGIN, 0, permitrootlogin prohibit-password, prohibit-password",
            "SSHD_PASSWORD_AUTH, 0, passwordauthentication no, no",
            "CERT_EXPIRY, 0, notAfter=Mar 31 12:00:00 2027 GMT, notAfter=Mar 31 12:00:00 2027 GMT",
    })
    void negativeObservationsAreSuccessfulCollections(String check, int exit, String out, String value) {
        var result = collector(true, bound(), linux(exit, out), null)
                .collect(control("Linux", check), "payments", NOW);

        assertThat(result.content()).contains("\"value\":\"" + value + "\"", "\"collectionStatus\":\"SUCCESS\"",
                "\"controlVersion\":\"2.0\"", "\"assetId\":\"host-1\"", "\"environment\":\"DEV\"",
                "\"assessment\":\"Awaiting Review\"");
    }

    @ParameterizedTest
    @CsvSource({
            "SELINUX, 127, ''",
            "SELINUX, 0, ''",
            "AUDITD, 1, inactive",
            "AUDITD, 3, unknown",
            "NTP_SYNC, 0, maybe",
            "SSHD_ROOT_LOGIN, 0, port 22",
            "CERT_EXPIRY, 0, unable to load certificate",
    })
    void errorsEmptyAndUnexpectedOutputFail(String check, int exit, String out) {
        Phase1Collector c = collector(true, bound(), linux(exit, out), null);

        assertThatThrownBy(() -> c.collect(control("Linux", check), "payments", NOW))
                .isInstanceOf(Phase1Collector.CollectionFailedException.class);
    }

    @Test
    void simulatedModeAndMissingAssetCollectNothing() {
        assertThatThrownBy(() -> collector(false, bound(), linux(0, "Enforcing"), null)
                .collect(control("Linux", "SELINUX"), "payments", NOW)).hasMessageContaining("off");

        Phase1Properties noAsset = bound();
        noAsset.getAssets().remove("linux");
        assertThatThrownBy(() -> collector(true, noAsset, linux(0, "Enforcing"), null)
                .collect(control("Linux", "SELINUX"), "payments", NOW)).hasMessageContaining("no asset bound");
    }

    @ParameterizedTest
    @CsvSource({"/tmp/a b.pem", "/tmp/a';id;'.pem", "/etc/../x.pem", "/etc/pki/server.key", "relative.pem", "''"})
    void certificatePathIsValidated(String path) {
        Phase1Properties p = bound();
        p.setCertificatePath(path);
        Phase1Collector c = collector(true, p, linux(0, "notAfter=Mar 31 12:00:00 2027 GMT"), null);

        assertThat(c.ready(control("Linux", "CERT_EXPIRY"))).isFalse();
    }

    @Test
    void rhel8ControlFailsOnARhel9Asset() {
        Phase1Collector c = collector(true, bound(), linux(0, "Enforcing"), null);

        assertThatThrownBy(() -> c.collect(control("Red Hat Enterprise Linux 8.x", "SELINUX"), "payments", NOW))
                .hasMessageContaining("not RHEL 8");
    }

    @Test
    void aStoppedContainerIsReportedByName() {
        Phase1Properties p = bound();
        p.setRunningContainers("pramaan-postgres");
        Phase1Collector c = collector(true, p, linux(0, "Enforcing"), null);

        assertThatThrownBy(() -> c.collect(control("Linux", "SELINUX"), "payments", NOW))
                .hasMessageContaining("container host-1 is not running");
    }

    @Test
    void absentRouteTlsIsCollectedButAMissingRouteFails() {
        var ok = collector(true, bound(), null, argv -> new Phase1Collector.CommandResult(0, "api:", ""));
        assertThat(ok.collect(control("OpenShift", "ROUTE_TLS"), "payments", NOW).content())
                .contains("\"value\":\"absent\"");

        var missing = collector(true, bound(), null,
                argv -> new Phase1Collector.CommandResult(1, "", "NotFound"));
        assertThatThrownBy(() -> missing.collect(control("OpenShift", "ROUTE_TLS"), "payments", NOW))
                .hasMessageContaining("NotFound");
    }

    @Test
    void awsFalseIsCollectedAndNullFails() {
        var no = collector(true, bound(), null, argv -> new Phase1Collector.CommandResult(0, "false\n", ""));
        assertThat(no.collect(control("Aurora MySQL", "AWS_STORAGE_ENCRYPTION"), "payments", NOW).content())
                .contains("\"value\":\"false\"");

        var none = collector(true, bound(), null, argv -> new Phase1Collector.CommandResult(0, "null", ""));
        assertThatThrownBy(() -> none.collect(control("Aurora MySQL", "AWS_STORAGE_ENCRYPTION"), "payments", NOW))
                .hasMessageContaining("unexpected");
    }
}
