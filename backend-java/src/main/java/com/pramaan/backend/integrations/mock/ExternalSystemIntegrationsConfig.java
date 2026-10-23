package com.pramaan.backend.integrations.mock;

import com.pramaan.backend.config.PramaanProperties;
import com.pramaan.backend.config.PramaanProperties.Integrations.Endpoint;
import com.pramaan.backend.application.ApplicationRepository;
import com.pramaan.backend.evidence.BulkUploadService;
import com.pramaan.backend.integrations.EnterpriseIntegration;
import com.pramaan.backend.integrations.sharepoint.SharePointIntegration;
import com.pramaan.backend.integrations.sharepoint.SharePointLibraryClient;
import com.pramaan.backend.rc.RcCatalogue;
import org.springframework.beans.factory.annotation.Value;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * SharePoint (folder-driven library) and ServiceNow (deterministic mock) evidence sources. Mock
 * implementations (the {@code mock} flag is on by default and no credentials are
 * read or stored — only a secret-free base URL from {@code pramaan.integrations.*}).
 * They register as scheduler sources {@code SHAREPOINT} / {@code SERVICENOW} and
 * feed the same {@code SchedulerRunExecutor → EvidenceIngestionService} path as
 * every other source; a live adapter can replace either bean behind
 * {@link EnterpriseIntegration} with no caller changes.
 */
@Configuration
@ConditionalOnProperty(prefix = "pramaan.integrations", name = "mock-enabled",
        havingValue = "true", matchIfMissing = true)
class ExternalSystemIntegrationsConfig {

    private static final Logger log = LoggerFactory.getLogger(ExternalSystemIntegrationsConfig.class);

    /**
     * SHAREPOINT is folder-driven (see {@link SharePointIntegration}); same bean/source name as before. The library
     * is simulated, so everything it yields is labelled mock.
     */
    @Bean
    EnterpriseIntegration sharePointIntegration(PramaanProperties props, SharePointLibraryClient library,
                                                ApplicationRepository applications, RcCatalogue rcs,
                                                BulkUploadService bulkValidation,
                                                @Value("${pramaan.sharepoint.folder:}") String folder) {
        Endpoint cfg = props.integrations().sharepointOrDefault();
        String baseUrl = cfg.baseUrlOrDefault("https://contoso.sharepoint.com/sites/compliance");
        log.info("SharePoint integration: mode={} mock={} site={} folder={}", library.mode(), cfg.mockOrDefault(),
                baseUrl, folder.isBlank() ? "(library root)" : folder);
        return new SharePointIntegration(library, applications, rcs, bulkValidation, folder, baseUrl);
    }

    @Bean
    EnterpriseIntegration serviceNowIntegration(PramaanProperties props) {
        Endpoint cfg = props.integrations().servicenowOrDefault();
        String baseUrl = cfg.baseUrlOrDefault("https://dev00000.service-now.com");
        log.info("ServiceNow integration: mock={} instance={}", cfg.mockOrDefault(), baseUrl);
        return new AbstractMockIntegration() {
            @Override public String sourceSystem() { return "SERVICENOW"; }
            @Override public boolean mock() { return cfg.mockOrDefault(); }
            @Override protected Map<String, String> extraMetadata() {
                return Map.of("system", "servicenow", "system.baseUrl", baseUrl, "system.mode",
                        cfg.mockOrDefault() ? "mock" : "live");
            }
            @Override protected List<String[]> catalog() {
                return List.of(
                        new String[]{"ITPP", "ITPP-C12", "change_request"},
                        new String[]{"ITPP", "ITPP-C14", "incident_record"},
                        new String[]{"C-SITE", "CSITE-C11", "incident_response_plan"});
            }
        };
    }
}
