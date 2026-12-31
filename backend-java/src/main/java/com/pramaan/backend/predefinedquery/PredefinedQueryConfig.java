package com.pramaan.backend.predefinedquery;

import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Chooses the active {@link PredefinedQueryExecutor} from
 * {@code pramaan.predefined-queries.mode} (SIMULATED | LIVE, default SIMULATED).
 * In LIVE mode, wires up one {@link TechnologyLiveExecutor} per technology that
 * has a real target — currently PostgreSQL (reuses the app's own datasource),
 * Aerospike ({@code pramaan.aerospike.*}), NGINX ({@code pramaan.nginx.*}),
 * Aurora MySQL ({@code pramaan.aurora-mysql.*}), YugabyteDB
 * ({@code pramaan.yugabytedb.*}), Oracle ({@code pramaan.oracle.*}), and RHEL
 * ({@code pramaan.rhel.*}, over SSH). A
 * technology with no live executor registered simply falls back to
 * SIMULATED_FALLBACK per-control, it doesn't disable LIVE mode for the
 * technologies that do have one.
 */
@Configuration
@EnableConfigurationProperties(Phase1Properties.class)
class PredefinedQueryConfig {

    private static final Logger log = LoggerFactory.getLogger(PredefinedQueryConfig.class);

    @Bean
    PredefinedQueryExecutor predefinedQueryExecutor(
            @Value("${pramaan.predefined-queries.mode:SIMULATED}") String mode,
            ObjectProvider<JdbcTemplate> jdbcTemplate,
            @Value("${pramaan.aerospike.host:localhost}") String aerospikeHost,
            @Value("${pramaan.aerospike.port:3000}") int aerospikePort,
            @Value("${pramaan.aerospike.namespace:test}") String aerospikeNamespace,
            @Value("${pramaan.nginx.host:localhost}") String nginxHost,
            @Value("${pramaan.nginx.port:8081}") int nginxPort,
            @Value("${pramaan.nginx.status-path:/nginx_status}") String nginxStatusPath,
            @Value("${pramaan.nginx.config-path:../infra/nginx/nginx.conf}") String nginxConfigPath,
            AuroraMysqlLiveExecutor auroraMysql,
            YugabyteLiveExecutor yugabyte,
            OracleLiveExecutor oracle,
            @Qualifier("linuxHost") RhelLiveExecutor rhel) {
        boolean live = "LIVE".equalsIgnoreCase(mode == null ? "" : mode.trim());
        if (!live) {
            log.info("predefined-query executor: SIMULATED");
            return new SimulatedPredefinedQueryExecutor();
        }

        List<TechnologyLiveExecutor> liveExecutors = new ArrayList<>();
        JdbcTemplate jdbc = jdbcTemplate.getIfAvailable();
        if (jdbc != null) {
            liveExecutors.add(new PostgresLiveExecutor(jdbc));
        } else {
            log.warn("predefined-query mode=LIVE requested but no JdbcTemplate/datasource is configured "
                    + "— PostgreSQL controls will fall back to SIMULATED_FALLBACK");
        }
        liveExecutors.add(new AerospikeLiveExecutor(aerospikeHost, aerospikePort, aerospikeNamespace));
        liveExecutors.add(new NginxLiveExecutor(nginxHost, nginxPort, nginxStatusPath, nginxConfigPath));
        liveExecutors.add(auroraMysql);
        liveExecutors.add(yugabyte);
        liveExecutors.add(oracle);
        liveExecutors.add(rhel);

        log.info("predefined-query executor: LIVE (PostgreSQL + Aerospike + NGINX + Aurora MySQL + YugabyteDB "
                + "+ Oracle + RHEL controls executed for real when their target is reachable; every other "
                + "technology falls back to SIMULATED_FALLBACK)");
        return new LivePredefinedQueryExecutor(liveExecutors);
    }

    @Bean
    AuroraMysqlLiveExecutor auroraMysqlLiveExecutor(
            @Value("${pramaan.aurora-mysql.host:localhost}") String host,
            @Value("${pramaan.aurora-mysql.port:3307}") int port,
            @Value("${pramaan.aurora-mysql.database:pramaan}") String database,
            @Value("${pramaan.aurora-mysql.user:root}") String user,
            @Value("${pramaan.aurora-mysql.password:pramaan}") String password) {
        return new AuroraMysqlLiveExecutor(host, port, database, user, password);
    }

    @Bean
    YugabyteLiveExecutor yugabyteLiveExecutor(
            @Value("${pramaan.yugabytedb.host:localhost}") String host,
            @Value("${pramaan.yugabytedb.port:5435}") int port,
            @Value("${pramaan.yugabytedb.database:yugabyte}") String database,
            @Value("${pramaan.yugabytedb.user:yugabyte}") String user,
            @Value("${pramaan.yugabytedb.password:}") String password) {
        return new YugabyteLiveExecutor(host, port, database, user, password);
    }

    @Bean
    OracleLiveExecutor oracleLiveExecutor(
            @Value("${pramaan.oracle.host:localhost}") String host,
            @Value("${pramaan.oracle.port:1521}") int port,
            @Value("${pramaan.oracle.service-name:FREEPDB1}") String serviceName,
            @Value("${pramaan.oracle.user:system}") String user,
            @Value("${pramaan.oracle.password:pramaan}") String password) {
        return new OracleLiveExecutor(host, port, serviceName, user, password);
    }

    @Bean("linuxHost")
    RhelLiveExecutor rhelLiveExecutor(
            @Value("${pramaan.rhel.host:localhost}") String host,
            @Value("${pramaan.rhel.port:2222}") int port,
            @Value("${pramaan.rhel.user:root}") String user,
            @Value("${pramaan.rhel.password:}") String password,
            @Value("${pramaan.rhel.private-key-path:}") String privateKeyPath) {
        return new RhelLiveExecutor(host, port, user, password, privateKeyPath);
    }

    @Bean("rhel8Host")
    RhelLiveExecutor rhel8LiveExecutor(
            @Value("${pramaan.rhel8.host:localhost}") String host,
            @Value("${pramaan.rhel8.port:2223}") int port,
            @Value("${pramaan.rhel8.user:root}") String user,
            @Value("${pramaan.rhel8.password:pramaan}") String password,
            @Value("${pramaan.rhel8.private-key-path:}") String privateKeyPath) {
        return new RhelLiveExecutor(host, port, user, password, privateKeyPath);
    }

    @Bean
    Phase1Collector phase1Collector(
            @Value("${pramaan.predefined-queries.mode:SIMULATED}") String mode,
            Phase1Properties properties,
            @Value("${spring.datasource.url:}") String datasourceUrl,
            @Value("${spring.datasource.username:}") String datasourceUser,
            @Value("${spring.datasource.password:}") String datasourcePassword,
            AuroraMysqlLiveExecutor auroraMysql,
            YugabyteLiveExecutor yugabyte,
            OracleLiveExecutor oracle,
            @Qualifier("linuxHost") RhelLiveExecutor linux,
            @Qualifier("rhel8Host") RhelLiveExecutor linux8) {
        Phase1Properties.Ontap ontap = properties.getOntap();
        RhelLiveExecutor ontapSsh = new RhelLiveExecutor(
                ontap.getHost(), ontap.getPort(), ontap.getUser(), ontap.getPassword(), ontap.getPrivateKeyPath());
        boolean live = properties.isEnabled() || "LIVE".equalsIgnoreCase(mode == null ? "" : mode.trim());
        // Own connection, not the application's JdbcTemplate: with vector-store=pgvector the application's data source
        // is the pgvector database, and its settings must not be recorded as the Postgres asset's.
        JdbcTemplate postgres = datasourceUrl.startsWith("jdbc:postgresql:")
                ? new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
                        datasourceUrl, datasourceUser, datasourcePassword))
                : null;
        return new Phase1Collector(live, properties, postgres, oracle.jdbc(), yugabyte.jdbc(), auroraMysql.jdbc(),
                linux::run, linux8::run, ontapSsh::run, Phase1Collector::runProcess);
    }
}
