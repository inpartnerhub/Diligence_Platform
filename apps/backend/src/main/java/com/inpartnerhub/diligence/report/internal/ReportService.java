package com.inpartnerhub.diligence.report.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import com.inpartnerhub.diligence.admin.Directory;
import com.inpartnerhub.diligence.admin.Directory.OrganizationSummary;
import com.inpartnerhub.diligence.dataroom.DocumentStorage;
import com.inpartnerhub.diligence.dataroom.PdfWatermark;
import com.inpartnerhub.diligence.finding.FindingDirectory;
import com.inpartnerhub.diligence.finding.FindingDirectory.ReleasedFinding;
import com.inpartnerhub.diligence.ingestion.PreviewRenderer;
import com.inpartnerhub.diligence.project.ProjectDirectory;
import com.inpartnerhub.diligence.project.ProjectDirectory.ProjectContext;
import com.inpartnerhub.diligence.project.ProjectDirectory.WorkstreamSummary;
import com.inpartnerhub.diligence.project.ProjectRole;
import com.inpartnerhub.diligence.report.ReportEvents.ReportChanged;
import com.inpartnerhub.diligence.security.CurrentUserProvider;
import com.inpartnerhub.diligence.security.RequiresRecentSignIn;
import com.inpartnerhub.diligence.shared.audit.RequestMetadata;
import com.inpartnerhub.diligence.shared.web.InvalidRequestException;
import com.inpartnerhub.diligence.shared.web.ResourceConflictException;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;
import com.inpartnerhub.diligence.shared.web.TemporaryFile;
import com.inpartnerhub.diligence.shared.web.UpstreamServiceException;

/**
 * Report builder with tiered multi-stage approval workflow (PRD RPT-01, RPT-03):
 * 1. Analyst/PM generates draft report (v1.0) from released findings
 * 2. Analyst submits draft for review
 * 3. Project Manager reviews and approves (enforcing four-eyes principle: author cannot approve own draft)
 * 4. Lead Partner signs off and releases to client
 * 5. Revision tracking preserves prior versions/artifacts and auto-increments major/minor version numbers.
 */
@Service
@Transactional
class ReportService {

    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
    static final int MAX_TITLE = 200;

    private static final Logger log = LoggerFactory.getLogger(ReportService.class);

    enum Format {
        DOCX, PDF, PPTX, XLSX
    }

    @FunctionalInterface
    interface Writer {
        void writeTo(OutputStream out) throws IOException;
    }

    record Download(String fileName, String contentType, Writer writer) {
    }

    private final ReportRepository reports;
    private final ReportFindingRepository reportFindings;
    private final ReportStatusHistoryRepository statusHistories;
    private final ProjectDirectory projects;
    private final Directory directory;
    private final FindingDirectory findings;
    private final DocumentStorage storage;
    private final PreviewRenderer renderer;
    private final PdfWatermark watermark;
    private final CurrentUserProvider currentUser;
    private final ApplicationEventPublisher events;
    private final ZoneId zone;
    private final Clock clock;
    // Report generation calls Gotenberg (up to the service timeout) and S3: it runs without a transaction and uses
    // these for its short database steps, so no pooled connection waits on the conversion (#141).
    private final TransactionOperations transactions;
    private final TransactionOperations readTransactions;

    @Autowired
    ReportService(ReportRepository reports, ReportFindingRepository reportFindings,
            ReportStatusHistoryRepository statusHistories, ProjectDirectory projects, Directory directory,
            FindingDirectory findings, DocumentStorage storage, PreviewRenderer renderer, PdfWatermark watermark,
            CurrentUserProvider currentUser, ApplicationEventPublisher events,
            @Value("${diligence.dataroom.watermark-zone:Asia/Jakarta}") ZoneId zone,
            PlatformTransactionManager transactionManager) {
        this(reports, reportFindings, statusHistories, projects, directory, findings, storage, renderer, watermark,
                currentUser, events, zone, Clock.systemDefaultZone(), new TransactionTemplate(transactionManager),
                readOnly(transactionManager));
    }

    ReportService(ReportRepository reports, ReportFindingRepository reportFindings,
            ReportStatusHistoryRepository statusHistories, ProjectDirectory projects, Directory directory,
            FindingDirectory findings, DocumentStorage storage, PreviewRenderer renderer, PdfWatermark watermark,
            CurrentUserProvider currentUser, ApplicationEventPublisher events, ZoneId zone, Clock clock,
            TransactionOperations transactions, TransactionOperations readTransactions) {
        this.reports = reports;
        this.reportFindings = reportFindings;
        this.statusHistories = statusHistories;
        this.projects = projects;
        this.directory = directory;
        this.findings = findings;
        this.storage = storage;
        this.renderer = renderer;
        this.watermark = watermark;
        this.currentUser = currentUser;
        this.events = events;
        this.zone = zone;
        this.clock = clock;
        this.transactions = transactions;
        this.readTransactions = readTransactions;
    }

    private static TransactionTemplate readOnly(PlatformTransactionManager transactionManager) {
        var template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        return template;
    }

    /** Report versions visible to the caller: the internal team sees all, client sees released reports only. */
    @Transactional(readOnly = true)
    List<Report> list(UUID projectId) {
        project(projectId);
        return reports.findByProjectIdOrderByVersionNumberDesc(projectId);
    }

    @Transactional(readOnly = true)
    List<ReportStatusHistory> history(UUID projectId, UUID reportId) {
        project(projectId);
        report(projectId, reportId);
        return statusHistories.findByProjectIdAndReportIdOrderByChangedAtAsc(projectId, reportId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    Report generate(UUID projectId, String title, String language) {
        return generate(projectId, title, language, null);
    }

    /** @param findingIds released findings to include (PRD RPT-01 "pilih temuan"); {@code null} includes all. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    Report generate(UUID projectId, String title, String language, List<UUID> findingIds) {
        return createReport(projectId, title, language, 1, 0, "v1.0", null, findingIds);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    Report generateRevision(UUID projectId, UUID previousReportId, String title, boolean major, String language) {
        return generateRevision(projectId, previousReportId, title, major, language, null);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    Report generateRevision(UUID projectId, UUID previousReportId, String title, boolean major, String language,
            List<UUID> findingIds) {
        var prev = readTransactions.execute(status -> report(projectId, previousReportId));
        int newMajor = major ? prev.getMajorVersion() + 1 : prev.getMajorVersion();
        int newMinor = major ? 0 : prev.getMinorVersion() + 1;
        String versionLabel = "v" + newMajor + "." + newMinor;
        String chosenTitle = title == null || title.isBlank() ? prev.getTitle() : title;
        String chosenLang = language == null || language.isBlank() ? prev.getLanguage() : language;
        return createReport(projectId, chosenTitle, chosenLang, newMajor, newMinor, versionLabel,
                "Revision " + versionLabel + " created from " + prev.getVersionLabel(), findingIds);
    }

    private record Draft(String projectCode, String title, String language, int versionNumber,
            List<ReleasedFinding> findings, ReportDocumentWriter.Content content) {
    }

    /**
     * Three steps (#141): read and validate in a short read-only transaction; write the DOCX, convert it to PDF with
     * Gotenberg and store both without a transaction; record the report in a second short transaction. A failure
     * after the files were stored removes them again.
     */
    private Report createReport(UUID projectId, String title, String language, int majorVersion, int minorVersion,
            String versionLabel, String note, List<UUID> findingIds) {
        var draft = readTransactions.execute(status -> draft(projectId, title, language, findingIds));
        var id = UUID.randomUUID();
        var docx = ReportDocumentWriter.write(draft.content());
        var pdf = toPdf(docx, id + ".docx");
        var base = "projects/%s/reports/%s".formatted(projectId, id);
        storage.put(base + ".docx", new ByteArrayInputStream(docx), docx.length, DOCX);
        try {
            var size = Files.size(pdf);
            try (var content = Files.newInputStream(pdf)) {
                storage.put(base + ".pdf", content, size, "application/pdf");
            }
            var authorId = me();
            return transactions.execute(status -> {
                var released = draft.findings();
                var report = reports.saveAndFlush(new Report(id, projectId, null, draft.versionNumber(), majorVersion,
                        minorVersion, versionLabel, draft.title(), draft.language(), released.size(), base + ".docx",
                        base + ".pdf", size, authorId));
                for (var i = 0; i < released.size(); i++) {
                    reportFindings.save(new ReportFinding(id, released.get(i).id(), projectId, i + 1));
                }
                statusHistories.save(new ReportStatusHistory(UUID.randomUUID(), id, projectId, null, "DRAFT",
                        authorId, note != null ? note : "Initial draft " + versionLabel + " generated"));
                events.publishEvent(new ReportChanged(projectId, draft.projectCode(), id, draft.versionNumber(),
                        draft.title(), "generated", Map.of("findings", String.valueOf(released.size()), "language",
                                draft.language(), "versionLabel", versionLabel),
                        RequestMetadata.capture()));
                return report;
            });
        } catch (IOException | RuntimeException ex) {
            deleteQuietly(base + ".docx", ex);
            deleteQuietly(base + ".pdf", ex);
            throw ex instanceof IOException io ? new UncheckedIOException(io) : (RuntimeException) ex;
        } finally {
            TemporaryFile.delete(pdf);
        }
    }

    /** Validation and everything the document needs, read in one transaction. */
    private Draft draft(UUID projectId, String title, String language, List<UUID> findingIds) {
        var context = writable(project(projectId));
        if (!context.canManage()) {
            throw new AccessDeniedException("Only partners and project managers generate reports");
        }
        var name = title == null || title.isBlank() ? null : title.strip();
        if (name == null || name.length() > MAX_TITLE) {
            throw new InvalidRequestException("Reports need a title of at most 200 characters");
        }
        var lang = language == null ? "id" : language.toLowerCase(Locale.ROOT);
        if (!lang.equals("id") && !lang.equals("en")) {
            throw new InvalidRequestException("Reports are written in Indonesian (id) or English (en)");
        }
        var released = selectFindings(projectId, findingIds);
        var summary = projects.summary(projectId).orElseThrow();
        var workstreams = projects.workstreams(projectId).stream()
                .collect(Collectors.toMap(WorkstreamSummary::id, WorkstreamSummary::type));
        var versionNumber = reports.lastVersion(projectId) + 1;
        var target = Optional.ofNullable(summary.targetOrganizationId()).flatMap(directory::findOrganization)
                .map(OrganizationSummary::name).orElse(null);
        var content = new ReportDocumentWriter.Content(summary.code(), summary.name(), target, name, versionNumber,
                lang, Instant.now(clock), zone, workstreams, released, findings.riskMatrix());
        return new Draft(context.code(), name, lang, versionNumber, released, content);
    }

    /** The released findings chosen for a new report version, in register order. */
    private List<ReleasedFinding> selectFindings(UUID projectId, List<UUID> findingIds) {
        var released = findings.released(projectId, null);
        if (released.isEmpty()) {
            throw new ResourceConflictException("Release at least one finding before generating a report");
        }
        if (findingIds == null) {
            return released;
        }
        var wanted = new HashSet<>(findingIds);
        if (wanted.isEmpty()) {
            throw new InvalidRequestException("Select at least one released finding for the report");
        }
        var selected = released.stream().filter(f -> wanted.contains(f.id())).toList();
        if (selected.size() != wanted.size()) {
            throw new InvalidRequestException("Reports can only include released findings of this project");
        }
        return selected;
    }

    /**
     * The findings a report version was generated from (its snapshot in {@code rpt.report_finding}), so exports such
     * as the PowerPoint match the approved report instead of whatever is released today.
     */
    private List<ReleasedFinding> includedFindings(UUID projectId, UUID reportId) {
        var byId = findings.released(projectId, null).stream()
                .collect(Collectors.toMap(ReleasedFinding::id, f -> f, (a, b) -> a));
        return reportFindings.findByReportIdOrderByPositionAsc(reportId).stream()
                .map(rf -> byId.get(rf.getFindingId()))
                .filter(Objects::nonNull)
                .toList();
    }

    /** Submit a report draft for manager review (RPT-03). */
    Report submitForReview(UUID projectId, UUID reportId, String note) {
        var context = writable(project(projectId));
        if (!context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER, ProjectRole.ANALYST)) {
            throw new AccessDeniedException("Only project team members can submit reports for review");
        }
        var report = report(projectId, reportId);
        if (report.getStatus() != ReportStatus.DRAFT) {
            throw new ResourceConflictException("Only draft reports can be submitted for review");
        }
        var userId = me();
        var fromStatus = report.getStatus().name();
        report.submitForReview(userId, Instant.now(clock));
        statusHistories.save(new ReportStatusHistory(UUID.randomUUID(), reportId, projectId, fromStatus,
                ReportStatus.SUBMITTED_FOR_REVIEW.name(), userId, note));
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "submitted_for_review", Map.of(), RequestMetadata.capture()));
        return report;
    }

    /** Project Manager approves the report; enforces four-eyes principle (author cannot approve own draft). */
    Report approveByManager(UUID projectId, UUID reportId, String note) {
        var context = writable(project(projectId));
        if (!context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER)) {
            throw new AccessDeniedException("Only project managers and partners can approve reports");
        }
        var report = report(projectId, reportId);
        if (report.getStatus() != ReportStatus.SUBMITTED_FOR_REVIEW) {
            throw new ResourceConflictException("Report must be submitted for review before manager approval");
        }
        var userId = me();
        if (userId.equals(report.getCreatedBy())) {
            throw new InvalidRequestException("Report authors cannot approve their own submissions (four-eyes principle)");
        }
        var fromStatus = report.getStatus().name();
        report.approveByManager(userId, Instant.now(clock));
        statusHistories.save(new ReportStatusHistory(UUID.randomUUID(), reportId, projectId, fromStatus,
                ReportStatus.APPROVED_BY_MANAGER.name(), userId, note));
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "manager_approved", Map.of(), RequestMetadata.capture()));
        return report;
    }

    /** Lead Partner releases the report to the client; released reports are strictly immutable. */
    @RequiresRecentSignIn("releasing a report to the client")
    Report releaseByPartner(UUID projectId, UUID reportId, String note) {
        var context = writable(project(projectId));
        if (!context.hasAnyRole(ProjectRole.PARTNER)) {
            throw new AccessDeniedException("Only partners can release reports to the client");
        }
        var report = report(projectId, reportId);
        if (report.getStatus().isReleased()) {
            throw new ResourceConflictException("This report was already released");
        }
        var userId = me();
        var fromStatus = report.getStatus().name();
        report.releaseByPartner(userId, Instant.now(clock));
        statusHistories.save(new ReportStatusHistory(UUID.randomUUID(), reportId, projectId, fromStatus,
                ReportStatus.RELEASED_BY_PARTNER.name(), userId, note));
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "issued", Map.of(), RequestMetadata.capture()));
        return report;
    }

    /** A partner issues a report (legacy endpoint alias for releaseByPartner). */
    @RequiresRecentSignIn("issuing a report to the client")
    Report issue(UUID projectId, UUID reportId) {
        return releaseByPartner(projectId, reportId, null);
    }

    /** Returns a report in review or approved stage back to DRAFT with a reason note. */
    Report returnDraft(UUID projectId, UUID reportId, String reason) {
        var context = writable(project(projectId));
        if (!context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER)) {
            throw new AccessDeniedException("Only project managers and partners can return reports to draft");
        }
        var report = report(projectId, reportId);
        if (report.getStatus().isReleased()) {
            throw new ResourceConflictException("Released reports cannot be returned to draft");
        }
        if (report.getStatus() == ReportStatus.DRAFT) {
            throw new ResourceConflictException("Report is already in draft state");
        }
        if (reason == null || reason.isBlank()) {
            throw new InvalidRequestException("A reason is required when returning a report to draft");
        }
        var userId = me();
        var fromStatus = report.getStatus().name();
        report.returnDraft(Instant.now(clock));
        statusHistories.save(new ReportStatusHistory(UUID.randomUUID(), reportId, projectId, fromStatus,
                ReportStatus.DRAFT.name(), userId, reason.strip()));
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "returned_to_draft", Map.of("reason", reason.strip()), RequestMetadata.capture()));
        return report;
    }

    void delete(UUID projectId, UUID reportId) {
        var context = writable(project(projectId));
        if (!context.canManage()) {
            throw new AccessDeniedException("Only partners and project managers delete report drafts");
        }
        var report = report(projectId, reportId);
        if (report.getStatus() != ReportStatus.DRAFT) {
            throw new ResourceConflictException("Only draft reports can be deleted");
        }
        reports.delete(report);
        reports.flush();
        storage.delete(report.getDocxKey());
        storage.delete(report.getPdfKey());
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "deleted", Map.of(), RequestMetadata.capture()));
    }

    /**
     * Internal team: Word or PDF as generated. Client: the released PDF, watermarked for them.
     */
    Download download(UUID projectId, UUID reportId, Format format) {
        var context = project(projectId);
        var report = report(projectId, reportId);
        var internal = context.isInternal();
        if (!internal && !report.getStatus().isReleased()) {
            throw new ResourceNotFoundException("Report", reportId);
        }
        var chosen = internal ? format : Format.PDF;
        var version = report.getMinorVersion() > 0 && report.getVersionLabel() != null
                ? report.getVersionLabel()
                : "v" + report.getVersionNumber();
        var base = "%s-%s-%s".formatted(context.code(), "report", version).toLowerCase(Locale.ROOT);
        events.publishEvent(new ReportChanged(projectId, context.code(), reportId, report.getVersionNumber(),
                report.getTitle(), "downloaded", Map.of("format", chosen.name(), "watermarked",
                        String.valueOf(!internal)), RequestMetadata.capture()));
        if (chosen == Format.DOCX) {
            return new Download(base + ".docx", DOCX, out -> copy(report.getDocxKey(), out));
        }
        if (chosen == Format.PPTX) {
            var user = currentUser.requireCurrentUser();
            var watermarkStr = user.displayName() == null || user.displayName().isBlank()
                    ? user.email() : user.displayName() + " (" + user.email() + ")";
            var summary = projects.summary(projectId).orElseThrow();
            var workstreams = projects.workstreams(projectId).stream()
                    .collect(Collectors.toMap(WorkstreamSummary::id, WorkstreamSummary::type));
            var target = Optional.ofNullable(summary.targetOrganizationId()).flatMap(directory::findOrganization)
                    .map(OrganizationSummary::name).orElse(null);
            var released = includedFindings(projectId, reportId);

            var pptxBytes = ReportPresentationWriter.write(new ReportPresentationWriter.Content(
                    summary.code(), summary.name(), target, report.getTitle(),
                    version, report.getVersionNumber(), report.getLanguage(),
                    Instant.now(clock), zone, workstreams, released, findings.riskMatrix(),
                    watermarkStr));

            return new Download(base + ".pptx", PPTX, out -> out.write(pptxBytes));
        }
        if (chosen == Format.XLSX) {
            var workstreams = projects.workstreams(projectId).stream()
                    .collect(Collectors.toMap(WorkstreamSummary::id, WorkstreamSummary::type));
            var xlsx = ReportSpreadsheetWriter.write(new ReportSpreadsheetWriter.Content(context.code(), version,
                    report.getLanguage(), workstreams, includedFindings(projectId, reportId)));
            return new Download(base + ".xlsx", ReportSpreadsheetWriter.CONTENT_TYPE, out -> out.write(xlsx));
        }
        if (internal) {
            return new Download(base + ".pdf", "application/pdf", out -> copy(report.getPdfKey(), out));
        }
        var stamp = watermark.captureForCurrentUser();
        return new Download(base + ".pdf", "application/pdf", out -> watermarked(report.getPdfKey(), stamp, out));
    }

    // ------------------------------------------------------------------ helpers

    private ProjectContext project(UUID projectId) {
        var context = projects.context(projectId)
                .orElseThrow(() -> new ResourceNotFoundException("Project", projectId));
        if (!context.isInternal() && !context.hasAnyRole(ProjectRole.CLIENT)) {
            throw new AccessDeniedException("Reports are not available to the target side");
        }
        return context;
    }

    private static ProjectContext writable(ProjectContext context) {
        if (context.archived()) {
            throw new ResourceConflictException("Project " + context.code() + " is archived");
        }
        return context;
    }

    private Report report(UUID projectId, UUID reportId) {
        return reports.findById(reportId).filter(r -> r.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResourceNotFoundException("Report", reportId));
    }

    /** Converts the DOCX with Gotenberg into a temporary file, which the caller deletes. */
    private Path toPdf(byte[] docx, String fileName) {
        var target = TemporaryFile.create("report", ".pdf");
        try {
            renderer.renderPdf(new ByteArrayInputStream(docx), fileName, DOCX, target);
            return target;
        } catch (RuntimeException ex) {
            TemporaryFile.delete(target);
            throw new UpstreamServiceException("The PDF rendition is not available right now", ex);
        }
    }

    private void copy(String key, OutputStream out) throws IOException {
        try (InputStream content = storage.get(key)) {
            content.transferTo(out);
        }
    }

    private void watermarked(String key, PdfWatermark.Stamp stamp, OutputStream out) throws IOException {
        var file = Files.createTempFile("report-", ".pdf");
        try {
            try (InputStream content = storage.get(key)) {
                Files.copy(content, file, StandardCopyOption.REPLACE_EXISTING);
            }
            if (stamp != null) {
                watermark.stamp(file, stamp, true, out);
            } else {
                watermark.stampForCurrentUser(file, true, out);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private void deleteQuietly(String key, Exception primary) {
        try {
            storage.delete(key);
        } catch (RuntimeException cleanupEx) {
            primary.addSuppressed(cleanupEx);
            log.warn("Failed to delete orphaned report artifact {} after failure: {}", key, cleanupEx.getMessage());
        }
    }

    private UUID me() {
        return currentUser.requireCurrentUser().id();
    }
}
