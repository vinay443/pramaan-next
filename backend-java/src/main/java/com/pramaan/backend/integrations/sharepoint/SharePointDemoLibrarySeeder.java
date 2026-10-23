package com.pramaan.backend.integrations.sharepoint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Seeds the demo library folder with the 5 sample files, only in FOLDER mode with the SharePoint mock enabled.
 * Idempotent: a file that already exists is left alone (never overwritten). The re-drop is the same file name in a
 * sub-folder, i.e. byte-identical content for the same evidence record.
 */
@Component
public class SharePointDemoLibrarySeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SharePointDemoLibrarySeeder.class);

    static final String AUDIT_JSON = "{\"audit_logging\":\"ENABLED\"}";
    static final String TLS_JSON = "{\"require_secure_transport\":\"OFF\"}";
    static final String PDF = "%PDF-1.4\n% DEMO / MOCK placeholder access review\n%%EOF\n";

    private final SharePointLibraryClient library;
    private final boolean mockEnabled;
    private final boolean seedEnabled;

    public SharePointDemoLibrarySeeder(SharePointLibraryClient library,
                                       @Value("${pramaan.integrations.sharepoint.mock:true}") boolean mockEnabled,
                                       @Value("${pramaan.sharepoint.mock.seed-enabled:true}") boolean seedEnabled) {
        this.library = library;
        this.mockEnabled = mockEnabled;
        this.seedEnabled = seedEnabled;
    }

    /** The 5 demo files: relative path -> bytes. */
    static Map<String, byte[]> files() {
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("NetBanking_UAT_RC-009_20261022_audit-logging.json", AUDIT_JSON.getBytes(StandardCharsets.UTF_8));
        m.put("Payments_UAT_RC-003_20261022_tls-config.json", TLS_JSON.getBytes(StandardCharsets.UTF_8));
        m.put("MobileBanking_UAT_RC-005_20261022_access-review.pdf", PDF.getBytes(StandardCharsets.UTF_8));
        m.put("random-notes.txt", "random notes, not named like evidence\n".getBytes(StandardCharsets.UTF_8));
        m.put("redrop/NetBanking_UAT_RC-009_20261022_audit-logging.json", AUDIT_JSON.getBytes(StandardCharsets.UTF_8));
        return m;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!mockEnabled || !seedEnabled || !(library instanceof FolderSharePointLibraryClient folder)) {
            return;
        }
        seed(folder.root());
    }

    void seed(Path root) {
        int created = 0;
        try {
            for (Map.Entry<String, byte[]> e : files().entrySet()) {
                Path target = root.resolve(e.getKey());
                if (Files.exists(target)) {
                    continue;
                }
                Files.createDirectories(target.getParent());
                Files.write(target, e.getValue());
                created++;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        if (created > 0) {
            log.info("SharePoint demo library seeded: {} file(s) in {} (DEMO / MOCK)", created, root);
        }
    }
}
