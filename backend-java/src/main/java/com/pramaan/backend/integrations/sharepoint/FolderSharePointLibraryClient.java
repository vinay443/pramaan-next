package com.pramaan.backend.integrations.sharepoint;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;

/** FOLDER mode: a local directory is the simulated SharePoint library (nothing leaves the machine). */
public class FolderSharePointLibraryClient implements SharePointLibraryClient {

    private final Path root;

    public FolderSharePointLibraryClient(Path root) {
        this.root = root.toAbsolutePath().normalize();
    }

    public Path root() {
        return root;
    }

    @Override
    public String mode() {
        return "FOLDER";
    }

    @Override
    public String notReadyReason() {
        return Files.isDirectory(root) ? null : "SharePoint library folder does not exist: " + root;
    }

    @Override
    public List<LibraryFile> listFiles(String folder) {
        String reason = notReadyReason();
        if (reason != null) {
            throw new IllegalStateException(reason);
        }
        Path start = folder == null || folder.isBlank() ? root : root.resolve(folder).normalize();
        if (!start.startsWith(root)) {
            throw new IllegalArgumentException("folder escapes the library root: " + folder);
        }
        if (!Files.isDirectory(start)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(start)) {
            return walk.filter(Files::isRegularFile)
                    .map(p -> describe(p))
                    .sorted(java.util.Comparator.comparing(LibraryFile::path))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private LibraryFile describe(Path p) {
        try {
            return new LibraryFile(root.relativize(p).toString().replace('\\', '/'), p.getFileName().toString(),
                    Files.size(p), Instant.ofEpochMilli(Files.getLastModifiedTime(p).toMillis()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public byte[] read(LibraryFile file) {
        Path p = root.resolve(file.path()).normalize();
        if (!p.startsWith(root)) {
            throw new IllegalArgumentException("path escapes the library root: " + file.path());
        }
        try {
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
