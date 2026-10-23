package com.pramaan.backend.integrations.sharepoint;

import java.util.List;

/**
 * GRAPH mode placeholder (extension point, deliberately not implemented): no Microsoft call is made. It exists so
 * {@code pramaan.sharepoint.mode=GRAPH} fails with a clear status instead of silently falling back to the folder.
 */
public class GraphSharePointLibraryClient implements SharePointLibraryClient {

    static final String NOT_CONFIGURED = "SharePoint GRAPH mode not configured";

    @Override
    public String mode() {
        return "GRAPH";
    }

    @Override
    public String notReadyReason() {
        return NOT_CONFIGURED;
    }

    @Override
    public List<LibraryFile> listFiles(String folder) {
        throw new IllegalStateException(NOT_CONFIGURED);
    }

    @Override
    public byte[] read(LibraryFile file) {
        throw new IllegalStateException(NOT_CONFIGURED);
    }
}
