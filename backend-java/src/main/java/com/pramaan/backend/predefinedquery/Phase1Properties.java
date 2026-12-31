package com.pramaan.backend.predefinedquery;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

/**
 * Approved asset bindings for the strict (Phase 1) controls, {@code pramaan.phase1.*}. Blank means not approved:
 * the control then reports Collection failed. Values are validated by {@link Phase1Collector} before use.
 */
@ConfigurationProperties("pramaan.phase1")
public class Phase1Properties {

    /** Collect strict controls even when the other predefined queries are SIMULATED. */
    private boolean enabled;
    /** Comma-separated local containers running at start-up (set by start.sh); blank = not checked. */
    private String runningContainers = "";
    private String environment = "";
    /** Asset id per target: postgres, yugabyte, aurora-mysql, oracle, linux, linux-rhel8, ontap, aws, openshift. */
    private Map<String, String> assets = new HashMap<>();
    private String tablespace = "";
    private String auditPolicy = "";
    private String certificatePath = "";
    /** Optional {@code sshd -T -C} match context, e.g. {@code user=root,host=h1,addr=10.0.0.1}. */
    private String sshdContext = "";
    private String awsCluster = "";
    private String namespace = "";
    private String route = "";
    private final Ontap ontap = new Ontap();

    public static class Ontap {
        private String host = "";
        private int port = 22;
        private String user = "";
        private String password = "";
        private String privateKeyPath = "";
        private String svm = "";
        private String volume = "";

        public String getHost() { return host; }
        public void setHost(String host) { this.host = host; }
        public int getPort() { return port; }
        public void setPort(int port) { this.port = port; }
        public String getUser() { return user; }
        public void setUser(String user) { this.user = user; }
        public String getPassword() { return password; }
        public void setPassword(String password) { this.password = password; }
        public String getPrivateKeyPath() { return privateKeyPath; }
        public void setPrivateKeyPath(String privateKeyPath) { this.privateKeyPath = privateKeyPath; }
        public String getSvm() { return svm; }
        public void setSvm(String svm) { this.svm = svm; }
        public String getVolume() { return volume; }
        public void setVolume(String volume) { this.volume = volume; }
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getRunningContainers() { return runningContainers; }
    public void setRunningContainers(String runningContainers) { this.runningContainers = runningContainers; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public Map<String, String> getAssets() { return assets; }
    public void setAssets(Map<String, String> assets) { this.assets = assets; }
    public String getTablespace() { return tablespace; }
    public void setTablespace(String tablespace) { this.tablespace = tablespace; }
    public String getAuditPolicy() { return auditPolicy; }
    public void setAuditPolicy(String auditPolicy) { this.auditPolicy = auditPolicy; }
    public String getCertificatePath() { return certificatePath; }
    public void setCertificatePath(String certificatePath) { this.certificatePath = certificatePath; }
    public String getSshdContext() { return sshdContext; }
    public void setSshdContext(String sshdContext) { this.sshdContext = sshdContext; }
    public String getAwsCluster() { return awsCluster; }
    public void setAwsCluster(String awsCluster) { this.awsCluster = awsCluster; }
    public String getNamespace() { return namespace; }
    public void setNamespace(String namespace) { this.namespace = namespace; }
    public String getRoute() { return route; }
    public void setRoute(String route) { this.route = route; }
    public Ontap getOntap() { return ontap; }
}
