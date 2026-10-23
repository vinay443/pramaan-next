package com.pramaan.backend.integrations.sharepoint;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Picks the library client from {@code pramaan.sharepoint.mode} (FOLDER by default, GRAPH = not configured). */
@Configuration
class SharePointLibraryConfig {

    @Bean
    SharePointLibraryClient sharePointLibraryClient(
            @Value("${pramaan.sharepoint.mode:FOLDER}") String mode,
            @Value("${pramaan.sharepoint.mock.root:./data/sharepoint-library}") String root) {
        return "GRAPH".equalsIgnoreCase(mode) ? new GraphSharePointLibraryClient()
                : new FolderSharePointLibraryClient(Path.of(root));
    }
}
