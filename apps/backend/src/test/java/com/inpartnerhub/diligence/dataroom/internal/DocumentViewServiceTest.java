package com.inpartnerhub.diligence.dataroom.internal;

import static com.inpartnerhub.diligence.dataroom.internal.DataRoomTestData.PROJECT;
import static com.inpartnerhub.diligence.dataroom.internal.DataRoomTestData.context;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipInputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.util.unit.DataSize;

import com.inpartnerhub.diligence.dataroom.DataRoomEvents.BulkDocumentDownloaded;
import com.inpartnerhub.diligence.dataroom.DataRoomEvents.DocumentDownloaded;
import com.inpartnerhub.diligence.dataroom.DataRoomEvents.DocumentViewed;
import com.inpartnerhub.diligence.dataroom.DocumentStorage;
import com.inpartnerhub.diligence.dataroom.RenditionKeys;
import com.inpartnerhub.diligence.dataroom.ScanResults.PreviewStatus;
import com.inpartnerhub.diligence.dataroom.ScanResults.Rendition;
import com.inpartnerhub.diligence.ingestion.internal.TestPdfs;
import com.inpartnerhub.diligence.project.ProjectRole;
import com.inpartnerhub.diligence.security.AuthenticatedUser;
import com.inpartnerhub.diligence.security.CurrentUserProvider;
import com.inpartnerhub.diligence.security.Role;
import com.inpartnerhub.diligence.shared.web.InvalidRequestException;
import com.inpartnerhub.diligence.shared.web.ResourceConflictException;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

class DocumentViewServiceTest {

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final DocumentVersionRepository versions = mock(DocumentVersionRepository.class);
    private final DataRoomAccess access = mock(DataRoomAccess.class);
    private final DocumentStorage storage = mock(DocumentStorage.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final MassDownloadGuard massDownloads = mock(MassDownloadGuard.class);
    private final DocumentViewService service = new DocumentViewService(documents, versions, access, storage,
            currentUser, events, new DataRoomProperties(ZoneId.of("Asia/Jakarta"), 2, DataSize.ofKilobytes(1)),
            new PreviewPageCache(storage, new PreviewCacheProperties(null, null, null), new SimpleMeterRegistry(),
                    Runnable::run, Clock.systemUTC()),
            massDownloads,
            Clock.fixed(Instant.parse("2026-11-03T02:00:00Z"), ZoneOffset.UTC));

    private final Folder folder = new Folder(PROJECT, null, "Legal", null);
    private Document document;
    private DocumentVersion version;

    @BeforeEach
    void setUp() {
        when(currentUser.requireCurrentUser()).thenReturn(new AuthenticatedUser(UUID.randomUUID(), "target",
                "budi@target.test", "Budi Santoso", Set.of(Role.TARGET)));
        givenRole(ProjectRole.TARGET);
        givenVersion("Kontrak.docx", DOCX, new Rendition(PreviewStatus.READY, 2, true, true));
    }

    @Test
    void openingIsLoggedAndReportsWhatTheViewerMayDo() {
        var viewable = service.open(PROJECT, document.getId(), null);

        assertThat(viewable.version()).isSameAs(version);
        assertThat(viewable.downloadAllowed()).isFalse();
        assertThat(viewable.printAllowed()).isFalse();
        assertThat(viewable.pdfAvailable()).isTrue();
        assertThat(viewable.originalAllowed()).isFalse();
        verify(events).publishEvent(any(DocumentViewed.class));
    }

    @Test
    void pagesAreWatermarkedAndOnlyServedForCleanVersionsWithinRange() throws Exception {
        var blank = new BufferedImage(600, 800, BufferedImage.TYPE_INT_RGB);
        var white = blank.createGraphics();
        white.setColor(java.awt.Color.WHITE);
        white.fillRect(0, 0, 600, 800);
        white.dispose();
        var png = new ByteArrayOutputStream();
        ImageIO.write(blank, "png", png);
        when(storage.get(RenditionKeys.page(PROJECT, version.getId(), 2)))
                .thenReturn(new ByteArrayInputStream(png.toByteArray()));

        var stamped = ImageIO.read(new ByteArrayInputStream(service.page(PROJECT, document.getId(), version.getId(),
                2)));

        assertThat(stamped.getWidth()).isEqualTo(600);
        assertThat(countNonWhite(stamped)).isGreaterThan(1000);
        assertThatThrownBy(() -> service.page(PROJECT, document.getId(), version.getId(), 3))
                .isInstanceOf(ResourceNotFoundException.class);

        version.recordScan(ScanStatus.INFECTED, DOCX, "sig", Instant.now());
        assertThatThrownBy(() -> service.page(PROJECT, document.getId(), version.getId(), 1))
                .isInstanceOf(ResourceConflictException.class);
    }

    @Test
    void downloadsFollowTheFolderPolicyExceptForManagers() {
        assertThatThrownBy(() -> service.download(PROJECT, document.getId(), null, null))
                .isInstanceOf(AccessDeniedException.class);
        verify(events, never()).publishEvent(any(DocumentDownloaded.class));

        givenRole(ProjectRole.PROJECT_MANAGER);
        var download = service.download(PROJECT, document.getId(), null, null);
        assertThat(download.format()).isEqualTo(DocumentViewService.Format.PDF);
        assertThat(download.fileName()).isEqualTo("Kontrak.pdf");
        verify(events).publishEvent(argThat((Object e) -> e instanceof DocumentDownloaded d && d.format().equals("pdf")));
    }

    @Test
    void targetsGetTheWatermarkedPdfAndTheInternalTeamMayTakeTheOriginal() throws Exception {
        folder.changePolicy(true, false);
        assertThatThrownBy(() -> service.download(PROJECT, document.getId(), null,
                DocumentViewService.Format.ORIGINAL)).isInstanceOf(AccessDeniedException.class);

        when(storage.get(RenditionKeys.pdf(PROJECT, version.getId())))
                .thenAnswer(inv -> new ByteArrayInputStream(TestPdfs.pages(2)));
        var out = new ByteArrayOutputStream();
        service.download(PROJECT, document.getId(), null, null).writer().writeTo(out);
        try (var pdf = Loader.loadPDF(out.toByteArray())) {
            assertThat(pdf.getNumberOfPages()).isEqualTo(2);
            assertThat(pdf.isEncrypted()).isTrue(); // print not allowed
            assertThat(pdf.getCurrentAccessPermission().canPrint()).isFalse();
            assertThat(new PDFTextStripper().getText(pdf)).contains("Budi Santoso").contains("budi@target.test");
        }

        givenRole(ProjectRole.ANALYST);
        when(storage.get(version.getObjectKey())).thenReturn(new ByteArrayInputStream(new byte[] { 7, 7 }));
        var original = service.download(PROJECT, document.getId(), null, DocumentViewService.Format.ORIGINAL);
        var bytes = new ByteArrayOutputStream();
        original.writer().writeTo(bytes);
        assertThat(original.contentType()).isEqualTo(DOCX);
        assertThat(bytes.toByteArray()).containsExactly(7, 7);
    }

    @Test
    void documentsWithoutPdfFormAreDownloadedAsOriginals() {
        folder.changePolicy(true, true);
        givenVersion("Email.eml", "message/rfc822", new Rendition(PreviewStatus.UNAVAILABLE, 0, false, true));

        assertThat(service.open(PROJECT, document.getId(), null).originalAllowed()).isTrue();
        assertThat(service.download(PROJECT, document.getId(), null, null).format())
                .isEqualTo(DocumentViewService.Format.ORIGINAL);
        assertThatThrownBy(() -> service.download(PROJECT, document.getId(), null, DocumentViewService.Format.PDF))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void versionsOfOtherDocumentsAreNotFound() {
        var other = UUID.randomUUID();
        when(versions.findById(other)).thenReturn(Optional.of(new DocumentVersion(other, UUID.randomUUID(), PROJECT,
                1, "k", "x.pdf", "application/pdf", 1, "h", UUID.randomUUID())));
        assertThatThrownBy(() -> service.open(PROJECT, document.getId(), other))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(DocumentViewService.pdfName("README")).isEqualTo("README.pdf");
    }

    @Test
    void bulkDownloadArchivesWatermarkedDocumentsInFolderHierarchy() throws Exception {
        folder.changePolicy(true, true);
        var subFolder = new Folder(PROJECT, folder.getId(), "Minutes", null);
        subFolder.changePolicy(true, true);

        var doc2 = new Document(PROJECT, subFolder.getId(), "AGM.pdf", UUID.randomUUID());
        var ver2 = new DocumentVersion(UUID.randomUUID(), doc2.getId(), PROJECT, 1, "projects/agm.pdf", "AGM.pdf",
                "application/pdf", 10, "h2", UUID.randomUUID());
        ver2.recordScan(ScanStatus.CLEAN, "application/pdf", null, Instant.now());
        ver2.recordRendition(new Rendition(PreviewStatus.READY, 1, false, false));
        doc2.useVersion(ver2);

        var context = context(ProjectRole.PARTNER);
        when(access.project(PROJECT)).thenReturn(context);
        when(access.folder(context, folder.getId())).thenReturn(folder);
        when(access.visibleFolders(context)).thenReturn(List.of(folder, subFolder));
        when(documents.findByFolderIdIn(any())).thenReturn(List.of(document, doc2));
        when(versions.findAllById(any())).thenReturn(List.of(version, ver2));

        when(storage.get(RenditionKeys.pdf(PROJECT, version.getId())))
                .thenAnswer(inv -> new ByteArrayInputStream(TestPdfs.pages(1)));
        when(storage.get(ver2.getObjectKey()))
                .thenAnswer(inv -> new ByteArrayInputStream(TestPdfs.pages(1)));

        var download = service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.PDF);
        assertThat(download.fileName()).isEqualTo("Legal.zip");
        // Audited and counted before streaming, inside the request (#62): the stream runs outside the transaction.
        verify(events).publishEvent(any(BulkDocumentDownloaded.class));
        verify(massDownloads).requireRecentSignIn(2);
        verify(massDownloads).record(PROJECT, 2);

        var out = new ByteArrayOutputStream();
        download.writer().writeTo(out);

        var entries = new java.util.ArrayList<String>();
        try (var zis = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
            var entry = zis.getNextEntry();
            while (entry != null) {
                entries.add(entry.getName());
                var bytes = zis.readAllBytes();
                try (var doc = Loader.loadPDF(bytes)) {
                    var text = new PDFTextStripper().getText(doc);
                    assertThat(text).contains("Budi Santoso");
                }
                entry = zis.getNextEntry();
            }
        }

        assertThat(entries).containsExactlyInAnyOrder("Legal/Kontrak.pdf", "Legal/Minutes/AGM.pdf");
        verify(events).publishEvent(any(BulkDocumentDownloaded.class)); // once, not again from the stream

        // The web app's pre-flight checks the same rules but logs nothing.
        service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.PDF, true);
        verify(events).publishEvent(any(BulkDocumentDownloaded.class));
        verify(massDownloads).record(PROJECT, 2);
        verify(massDownloads, org.mockito.Mockito.times(2)).requireRecentSignIn(2);
    }

    @Test
    void bulkDownloadRejectsSelectionsAboveTheLimitsBeforeStreaming() {
        folder.changePolicy(true, true);
        var context = context(ProjectRole.PARTNER);
        when(access.project(PROJECT)).thenReturn(context);
        when(access.folder(context, folder.getId())).thenReturn(folder);
        when(access.visibleFolders(context)).thenReturn(List.of(folder));

        // three documents against a limit of two
        var docs = new java.util.ArrayList<Document>();
        var vers = new java.util.ArrayList<DocumentVersion>();
        for (var i = 0; i < 3; i++) {
            var doc = new Document(PROJECT, folder.getId(), "D" + i + ".pdf", UUID.randomUUID());
            var ver = new DocumentVersion(UUID.randomUUID(), doc.getId(), PROJECT, 1, "projects/d" + i + ".pdf",
                    "D" + i + ".pdf", "application/pdf", 10, "h" + i, UUID.randomUUID());
            ver.recordScan(ScanStatus.CLEAN, "application/pdf", null, Instant.now());
            ver.recordRendition(new Rendition(PreviewStatus.READY, 1, false, false));
            doc.useVersion(ver);
            docs.add(doc);
            vers.add(ver);
        }
        when(documents.findByFolderIdIn(any())).thenReturn(docs);
        when(versions.findAllById(any())).thenReturn(vers);

        assertThatThrownBy(() -> service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.PDF))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("3 documents")
                .hasMessageContaining("at most 2 documents");
        verifyNoInteractions(storage);

        // two documents, but larger than the 1 KB size limit
        var big = new DocumentVersion(UUID.randomUUID(), docs.get(0).getId(), PROJECT, 2, "projects/big.pdf",
                "Big.pdf", "application/pdf", 4096, "hb", UUID.randomUUID());
        big.recordScan(ScanStatus.CLEAN, "application/pdf", null, Instant.now());
        big.recordRendition(new Rendition(PreviewStatus.READY, 1, false, false));
        docs.get(0).useVersion(big);
        when(documents.findByFolderIdIn(any())).thenReturn(docs.subList(0, 2));
        when(versions.findAllById(any())).thenReturn(List.of(big, vers.get(1)));

        assertThatThrownBy(() -> service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.PDF))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("MB");
    }

    @Test
    void bulkDownloadRejectsWhenNoFoldersPermitDownload() {
        folder.changePolicy(false, false);
        var context = context(ProjectRole.TARGET);
        when(access.project(PROJECT)).thenReturn(context);
        when(access.folder(context, folder.getId())).thenReturn(folder);
        when(access.visibleFolders(context)).thenReturn(List.of(folder));

        assertThatThrownBy(() -> service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.PDF))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("Downloading is not allowed");
    }

    @Test
    void bulkDownloadRejectsOriginalFormatForNonInternalUsers() {
        folder.changePolicy(true, true);
        for (var role : List.of(ProjectRole.TARGET, ProjectRole.OBSERVER)) {
            var context = context(role);
            when(access.project(PROJECT)).thenReturn(context);
            when(access.folder(context, folder.getId())).thenReturn(folder);
            when(access.visibleFolders(context)).thenReturn(List.of(folder));

            assertThatThrownBy(() -> service.bulkDownload(PROJECT, folder.getId(), DocumentViewService.Format.ORIGINAL))
                    .isInstanceOf(AccessDeniedException.class)
                    .hasMessageContaining("Only the internal team can download original files");
        }
        verifyNoInteractions(storage);
        verify(events, never()).publishEvent(any(BulkDocumentDownloaded.class));
    }

    private void givenRole(ProjectRole role) {
        var context = context(role);
        when(access.project(PROJECT)).thenReturn(context);
        when(access.folder(context, folder.getId())).thenReturn(folder);
    }

    private void givenVersion(String name, String type, Rendition rendition) {
        document = new Document(PROJECT, folder.getId(), name, UUID.randomUUID());
        version = new DocumentVersion(UUID.randomUUID(), document.getId(), PROJECT, 1, "projects/k", name, type, 10,
                "h", UUID.randomUUID());
        version.recordScan(ScanStatus.CLEAN, type, null, Instant.now());
        version.recordRendition(rendition);
        document.useVersion(version);
        when(documents.findById(document.getId())).thenReturn(Optional.of(document));
        when(versions.findById(version.getId())).thenReturn(Optional.of(version));
    }

    private static int countNonWhite(BufferedImage image) {
        var count = 0;
        for (var x = 0; x < image.getWidth(); x++) {
            for (var y = 0; y < image.getHeight(); y++) {
                if ((image.getRGB(x, y) & 0xffffff) != 0xffffff) {
                    count++;
                }
            }
        }
        return count;
    }
}
