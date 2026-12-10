package com.inpartnerhub.diligence.dataroom.internal;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.inpartnerhub.diligence.dataroom.DataRoomEvents.BulkDocumentDownloaded;
import com.inpartnerhub.diligence.dataroom.DataRoomEvents.DocumentDownloaded;
import com.inpartnerhub.diligence.dataroom.DataRoomEvents.DocumentViewed;
import com.inpartnerhub.diligence.dataroom.DocumentStorage;
import com.inpartnerhub.diligence.dataroom.RenditionKeys;
import com.inpartnerhub.diligence.project.ProjectDirectory.ProjectContext;
import com.inpartnerhub.diligence.project.ProjectRole;
import com.inpartnerhub.diligence.security.CurrentUserProvider;
import com.inpartnerhub.diligence.shared.audit.RequestMetadata;
import com.inpartnerhub.diligence.shared.web.InvalidRequestException;
import com.inpartnerhub.diligence.shared.web.ResourceConflictException;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;
import com.inpartnerhub.diligence.shared.web.UpstreamServiceException;

/**
 * Viewing and downloading (PRD DOC-03, DOC-04, DOC-05). Only CLEAN versions are served. Previews are page images
 * stamped with the viewer's watermark, so the file itself never reaches a browser that may not download it.
 * Download and print follow the folder policy (denied by default); the project's partners and managers, who set the
 * policy, are not bound by it. Views and downloads are audited.
 */
@Service
@Transactional
class DocumentViewService {

    private static final Logger log = LoggerFactory.getLogger(DocumentViewService.class);

    enum Format {
        /** Watermarked PDF: the original PDF or the rendition of an Office/image file. */
        PDF,
        /** The uploaded file unchanged: internal team only, or when there is no PDF form (e.g. e-mail). */
        ORIGINAL
    }

    record Viewable(Document document, DocumentVersion version, boolean downloadAllowed, boolean printAllowed,
            boolean pdfAvailable, boolean originalAllowed) {
    }

    record Download(String fileName, String contentType, Format format, Writer writer) {
    }

    record BulkDownload(String fileName, Writer writer) {
    }

    @FunctionalInterface
    interface Writer {
        void writeTo(OutputStream out) throws IOException;
    }

    private final DocumentRepository documents;
    private final DocumentVersionRepository versions;
    private final DataRoomAccess access;
    private final DocumentStorage storage;
    private final CurrentUserProvider currentUser;
    private final ApplicationEventPublisher events;
    private final DataRoomProperties properties;
    private final PreviewPageCache pages;
    private final MassDownloadGuard massDownloads;
    private final Clock clock;

    @Autowired
    DocumentViewService(DocumentRepository documents, DocumentVersionRepository versions, DataRoomAccess access,
            DocumentStorage storage, CurrentUserProvider currentUser, ApplicationEventPublisher events,
            DataRoomProperties properties, PreviewPageCache pages, MassDownloadGuard massDownloads) {
        this(documents, versions, access, storage, currentUser, events, properties, pages, massDownloads,
                Clock.systemUTC());
    }

    DocumentViewService(DocumentRepository documents, DocumentVersionRepository versions, DataRoomAccess access,
            DocumentStorage storage, CurrentUserProvider currentUser, ApplicationEventPublisher events,
            DataRoomProperties properties, PreviewPageCache pages, MassDownloadGuard massDownloads, Clock clock) {
        this.documents = documents;
        this.versions = versions;
        this.access = access;
        this.storage = storage;
        this.currentUser = currentUser;
        this.events = events;
        this.properties = properties;
        this.pages = pages;
        this.massDownloads = massDownloads;
        this.clock = clock;
    }

    /** Opens a version (default: current) in the viewer; logged as a view. */
    Viewable open(UUID projectId, UUID documentId, UUID versionId) {
        var viewable = viewable(projectId, documentId, versionId);
        events.publishEvent(new DocumentViewed(projectId, documentId, viewable.version().getId(),
                RequestMetadata.capture()));
        return viewable;
    }

    /** One preview page as PNG with the viewer's watermark; the unwatermarked image comes from the page cache. */
    @Transactional(readOnly = true)
    byte[] page(UUID projectId, UUID documentId, UUID versionId, int pageNumber) {
        var version = viewable(projectId, documentId, versionId).version();
        if (version.getPreviewStatus() != PreviewState.READY) {
            throw new ResourceConflictException("No preview is available for this version");
        }
        if (pageNumber < 1 || pageNumber > version.getPageCount()) {
            throw new ResourceNotFoundException("Page", pageNumber);
        }
        try {
            var png = pages.page(projectId, version.getId(), pageNumber, version.getPageCount());
            return Watermarker.stampPng(png, stamp());
        } catch (IOException | RuntimeException ex) {
            throw new UpstreamServiceException("The preview page could not be loaded", ex);
        }
    }

    /** Checks the policy, logs the download and returns how to stream it (outside the transaction). */
    Download download(UUID projectId, UUID documentId, UUID versionId, Format requested) {
        var viewable = viewable(projectId, documentId, versionId);
        if (!viewable.downloadAllowed()) {
            throw new AccessDeniedException("Downloading is not allowed in this folder");
        }
        var format = requested != null ? requested : viewable.pdfAvailable() ? Format.PDF : Format.ORIGINAL;
        if (format == Format.PDF && !viewable.pdfAvailable()) {
            throw new InvalidRequestException("This document has no PDF form; download the original instead");
        }
        if (format == Format.ORIGINAL && !viewable.originalAllowed()) {
            throw new AccessDeniedException("Only the internal team can download the original file");
        }
        var version = viewable.version();
        events.publishEvent(new DocumentDownloaded(projectId, documentId, version.getId(),
                format.name().toLowerCase(Locale.ROOT), RequestMetadata.capture()));
        massDownloads.record(projectId, 1);
        if (format == Format.ORIGINAL) {
            var key = version.getObjectKey();
            return new Download(version.getFileName(), contentType(version), format, out -> {
                try (var content = storage.get(key)) {
                    content.transferTo(out);
                }
            });
        }
        var key = version.isDetectedPdf() ? version.getObjectKey() : RenditionKeys.pdf(projectId, version.getId());
        var stamp = stamp();
        var printAllowed = viewable.printAllowed();
        return new Download(pdfName(version.getFileName()), "application/pdf", format,
                out -> watermarkedPdf(key, stamp, printAllowed, out));
    }

    /**
     * Bulk downloads all clean documents from a folder (and its subfolders), or the entire project,
     * maintaining folder hierarchy inside a watermarked ZIP archive (PRD DOC-05).
     */
    BulkDownload bulkDownload(UUID projectId, UUID folderId, Format requested) {
        return bulkDownload(projectId, folderId, requested, false);
    }

    /**
     * @param preflight only check access, limits and step-up (the web app's pre-flight); nothing is logged and the
     *                  returned writer must not be used
     */
    BulkDownload bulkDownload(UUID projectId, UUID folderId, Format requested, boolean preflight) {
        var context = access.project(projectId);
        var allFolders = access.visibleFolders(context);
        var foldersById = allFolders.stream().collect(Collectors.toMap(Folder::getId, f -> f));

        Folder targetRoot = null;
        Set<UUID> scopeFolderIds = new HashSet<>();
        if (folderId != null) {
            targetRoot = access.folder(context, folderId);
            scopeFolderIds.add(folderId);
            boolean added = true;
            while (added) {
                added = false;
                for (Folder f : allFolders) {
                    if (f.getParentId() != null && scopeFolderIds.contains(f.getParentId()) && scopeFolderIds.add(f.getId())) {
                        added = true;
                    }
                }
            }
        } else {
            scopeFolderIds.addAll(foldersById.keySet());
        }

        boolean managers = context.canManage();
        Set<UUID> allowedFolderIds = scopeFolderIds.stream()
                .filter(id -> {
                    Folder f = foldersById.get(id);
                    return f != null && (managers || f.isDownloadAllowed());
                })
                .collect(Collectors.toSet());

        if (allowedFolderIds.isEmpty()) {
            throw new AccessDeniedException("Downloading is not allowed in the selected folder(s)");
        }

        var docs = documents.findByFolderIdIn(allowedFolderIds).stream()
                .filter(d -> d.getCurrentVersionId() != null && d.getScanStatus() == ScanStatus.CLEAN)
                .toList();

        var versionIds = docs.stream().map(Document::getCurrentVersionId).toList();
        var currentVersions = versions.findAllById(versionIds).stream()
                .filter(v -> v.getScanStatus() == ScanStatus.CLEAN)
                .collect(Collectors.toMap(DocumentVersion::getId, v -> v));

        UUID baseParentId = targetRoot != null ? targetRoot.getParentId() : null;

        var stamp = stamp();
        boolean isInternal = internal(context);
        Format format = requested != null ? requested : Format.PDF;
        if (format == Format.ORIGINAL && !isInternal) {
            throw new AccessDeniedException("Only the internal team can download original files");
        }

        // Decide every entry first, so the limits are checked before anything is streamed (DOC-05).
        var entries = new ArrayList<BulkEntry>();
        long plannedBytes = 0;
        for (Document doc : docs) {
            DocumentVersion version = currentVersions.get(doc.getCurrentVersionId());
            Folder docFolder = version == null ? null : foldersById.get(doc.getFolderId());
            if (docFolder == null) continue;

            boolean pdfAvailable = version.getPreviewStatus() == PreviewState.READY
                    || (version.isDetectedPdf() && version.getPreviewStatus() != PreviewState.FAILED);
            boolean originalAllowed = !pdfAvailable || isInternal;

            Format docFormat = format;
            if (docFormat == Format.PDF && !pdfAvailable) {
                if (!originalAllowed) continue;
                docFormat = Format.ORIGINAL;
            }
            entries.add(new BulkEntry(doc, version, docFolder, docFormat));
            plannedBytes += version.getSizeBytes();
        }
        checkBulkLimits(entries.size(), plannedBytes);
        massDownloads.requireRecentSignIn(entries.size());
        if (!preflight) {
            // Logged here, inside the request's transaction: the archive is streamed after it has ended, and audit
            // listeners only receive events published in a transaction (an event from the stream was lost).
            events.publishEvent(new BulkDocumentDownloaded(projectId, folderId, entries.size(), plannedBytes,
                    RequestMetadata.capture()));
            massDownloads.record(projectId, entries.size());
        }

        String zipFileName;
        if (targetRoot != null) {
            zipFileName = sanitizeZipName(targetRoot.getName()) + ".zip";
        } else {
            zipFileName = sanitizeZipName(context.code() + "-dataroom") + ".zip";
        }

        return new BulkDownload(zipFileName, out -> {
            long totalBytes = 0;
            int count = 0;
            Set<String> usedPaths = new HashSet<>();

            try (var zipOut = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                for (BulkEntry planned : entries) {
                    Document doc = planned.document();
                    DocumentVersion version = planned.version();
                    Folder docFolder = planned.folder();
                    Format docFormat = planned.format();

                    String folderPath = computeRelativePath(docFolder, foldersById, baseParentId);
                    String baseDocName = docFormat == Format.PDF ? pdfName(doc.getName()) : doc.getName();
                    String entryPath = deduplicatePath(folderPath + baseDocName, usedPaths);

                    var entry = new ZipEntry(entryPath);
                    entry.setTime(version.getUploadedAt().toEpochMilli());
                    zipOut.putNextEntry(entry);

                    if (docFormat == Format.ORIGINAL) {
                        try (var content = storage.get(version.getObjectKey())) {
                            long written = content.transferTo(zipOut);
                            totalBytes += written;
                        }
                    } else {
                        var key = version.isDetectedPdf() ? version.getObjectKey() : RenditionKeys.pdf(projectId, version.getId());
                        boolean printAllowed = managers || docFolder.isPrintAllowed();
                        // Source and stamped copy live in temporary files, never fully in memory: documents may be
                        // up to 100 MB each and one archive holds many of them.
                        var tempPdf = Files.createTempFile("bulk-", ".pdf");
                        Path stampedPdf = null;
                        try {
                            stampedPdf = Files.createTempFile("bulk-stamped-", ".pdf");
                            try (InputStream content = storage.get(key)) {
                                Files.copy(content, tempPdf, StandardCopyOption.REPLACE_EXISTING);
                            }
                            try (var stamped = Files.newOutputStream(stampedPdf)) {
                                Watermarker.stampPdf(tempPdf, stamp, printAllowed, stamped);
                            }
                            totalBytes += Files.copy(stampedPdf, zipOut);
                        } finally {
                            if (stampedPdf != null) {
                                Files.deleteIfExists(stampedPdf);
                            }
                            Files.deleteIfExists(tempPdf);
                        }
                    }
                    zipOut.closeEntry();
                    count++;
                }
                zipOut.finish();
            }

            log.debug("Bulk download of project {} streamed {} documents, {} bytes", projectId, count, totalBytes);
        });
    }

    private record BulkEntry(Document document, DocumentVersion version, Folder folder, Format format) {
    }

    /** Rejects a bulk download that is too large to stream safely (DOC-05); the user narrows the selection. */
    private void checkBulkLimits(int files, long bytes) {
        int maxFiles = properties.bulkDownloadMaxFiles();
        long maxBytes = properties.bulkDownloadMaxSize().toBytes();
        if (files > maxFiles || bytes > maxBytes) {
            throw new ResourceConflictException(("The selection has %d documents (%d MB); a bulk download may contain "
                    + "at most %d documents and %d MB. Download a smaller folder.")
                    .formatted(files, bytes / (1024 * 1024), maxFiles, maxBytes / (1024 * 1024)));
        }
    }

    static String computeRelativePath(Folder folder, Map<UUID, Folder> foldersById, UUID baseParentId) {
        List<String> segments = new ArrayList<>();
        Folder current = folder;
        int depth = 0;
        while (current != null && depth++ < 32) {
            if (Objects.equals(current.getId(), baseParentId)) {
                break;
            }
            segments.add(0, sanitizePathSegment(current.getName()));
            if (Objects.equals(current.getParentId(), baseParentId)) {
                break;
            }
            current = current.getParentId() == null ? null : foldersById.get(current.getParentId());
        }
        if (segments.isEmpty()) {
            return "";
        }
        return String.join("/", segments) + "/";
    }

    static String sanitizePathSegment(String name) {
        return name.replace('/', '_').replace('\\', '_').strip();
    }

    static String sanitizeZipName(String name) {
        String clean = name.replaceAll("[^a-zA-Z0-9._-]", "_").strip();
        return clean.isEmpty() ? "documents" : clean;
    }

    static String deduplicatePath(String path, Set<String> used) {
        if (used.add(path)) {
            return path;
        }
        int dot = path.lastIndexOf('.');
        String prefix = dot > 0 ? path.substring(0, dot) : path;
        String ext = dot > 0 ? path.substring(dot) : "";
        int index = 1;
        while (!used.add(prefix + " (" + index + ")" + ext)) {
            index++;
        }
        return prefix + " (" + index + ")" + ext;
    }

    private Viewable viewable(UUID projectId, UUID documentId, UUID versionId) {
        var context = access.project(projectId);
        var document = documents.findById(documentId).filter(d -> d.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResourceNotFoundException("Document", documentId));
        var folder = access.folder(context, document.getFolderId()); // RLS + analyst workstream scope
        var id = versionId == null ? document.getCurrentVersionId() : versionId;
        var version = versions.findById(id).filter(v -> v.getDocumentId().equals(documentId))
                .orElseThrow(() -> new ResourceNotFoundException("Version", id));
        if (version.getScanStatus() != ScanStatus.CLEAN) {
            throw new ResourceConflictException("This version has not passed the security scan");
        }
        var managers = context.canManage();
        var pdfAvailable = version.getPreviewStatus() == PreviewState.READY
                || version.isDetectedPdf() && version.getPreviewStatus() != PreviewState.FAILED;
        return new Viewable(document, version, managers || folder.isDownloadAllowed(),
                managers || folder.isPrintAllowed(), pdfAvailable, !pdfAvailable || internal(context));
    }

    private static boolean internal(ProjectContext context) {
        return context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER, ProjectRole.ANALYST);
    }

    private Watermarker.Stamp stamp() {
        var user = currentUser.requireCurrentUser();
        var name = user.displayName() == null || user.displayName().isBlank() ? user.username() : user.displayName();
        return new Watermarker.Stamp(name, user.email(), RequestMetadata.capture().ipAddress(), Instant.now(clock),
                properties.watermarkZone());
    }

    private void watermarkedPdf(String key, Watermarker.Stamp stamp, boolean printAllowed, OutputStream out)
            throws IOException {
        var file = Files.createTempFile("download-", ".pdf");
        try {
            try (InputStream content = storage.get(key)) {
                Files.copy(content, file, StandardCopyOption.REPLACE_EXISTING);
            }
            Watermarker.stampPdf(file, stamp, printAllowed, out);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static String contentType(DocumentVersion version) {
        return version.getDetectedContentType() != null ? version.getDetectedContentType() : version.getContentType();
    }

    static String pdfName(String fileName) {
        var dot = fileName.lastIndexOf('.');
        return (dot > 0 ? fileName.substring(0, dot) : fileName) + ".pdf";
    }
}
