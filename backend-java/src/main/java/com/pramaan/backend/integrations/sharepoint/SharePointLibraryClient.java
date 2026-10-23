package com.pramaan.backend.integrations.sharepoint;

import java.time.Instant;
import java.util.List;

/**
 * Read access to a SharePoint document library. Two modes exist behind this interface:
 * <ul>
 *   <li>{@code FOLDER} - a local directory standing in for the library ({@link FolderSharePointLibraryClient}).</li>
 *   <li>{@code GRAPH} - Microsoft Graph. Documented extension point only: {@link GraphSharePointLibraryClient}
 *       reports "GRAPH mode not configured". A real client would read the tenant, site and drive ids and the
 *       app-registration secret from environment variables named in {@code pramaan.sharepoint.graph.*}; no
 *       credential is ever stored in code or config.</li>
 * </ul>
 */
public interface SharePointLibraryClient {

    /** One file in the library; {@code path} is relative to the library root, '/'-separated. */
    record LibraryFile(String path, String name, long sizeBytes, Instant modified) {}

    /** FOLDER or GRAPH. */
    String mode();

    /** Null when the library can be read, else a one-line reason it cannot. */
    String notReadyReason();

    /** Every file under {@code folder} (blank = the library root), recursively, sorted by path. */
    List<LibraryFile> listFiles(String folder);

    byte[] read(LibraryFile file);
}
