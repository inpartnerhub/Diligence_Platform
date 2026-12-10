package com.inpartnerhub.diligence.dataroom.internal;

import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.inpartnerhub.diligence.dataroom.AnnotationFindings;
import com.inpartnerhub.diligence.project.ProjectRole;
import com.inpartnerhub.diligence.security.CurrentUserProvider;
import com.inpartnerhub.diligence.shared.web.InvalidRequestException;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;

/**
 * In-viewer annotations linked to findings or internal notes (PRD DOC-08). Only internal team members
 * can view annotations; target users cannot see them. Analysts, managers, and partners can create,
 * update, and delete annotations.
 */
@Service
@Transactional
class DocumentAnnotationService {

    private final DocumentAnnotationRepository annotations;
    private final DocumentRepository documents;
    private final DataRoomAccess access;
    private final CurrentUserProvider currentUser;
    private final AnnotationFindings findings;

    DocumentAnnotationService(DocumentAnnotationRepository annotations, DocumentRepository documents,
            DataRoomAccess access, CurrentUserProvider currentUser, AnnotationFindings findings) {
        this.annotations = annotations;
        this.documents = documents;
        this.access = access;
        this.currentUser = currentUser;
        this.findings = findings;
    }

    @Transactional(readOnly = true)
    List<DocumentAnnotation> list(UUID projectId, UUID documentId) {
        var context = access.project(projectId);
        if (!context.isInternal()) {
            throw new AccessDeniedException("Annotations are internal working papers and not visible to target users");
        }
        var doc = verifyDocumentExists(projectId, documentId);
        access.folder(context, doc.getFolderId());
        return annotations.findByProjectIdAndDocumentIdOrderByPageNumberAscCreatedAtAsc(projectId, documentId);
    }

    @Transactional(readOnly = true)
    List<DocumentAnnotation> listByFinding(UUID projectId, UUID findingId) {
        var context = access.project(projectId);
        if (!context.isInternal()) {
            throw new AccessDeniedException("Annotations are internal working papers and not visible to target users");
        }
        // Workstream scope: an analyst limited to a subset of workstreams must not see annotations on documents
        // outside those workstreams. Silently drop annotations whose document is not in a folder the caller covers.
        var visibleFolderIds = access.visibleFolders(context).stream()
                .map(Folder::getId)
                .collect(Collectors.toSet());
        if (visibleFolderIds.isEmpty()) {
            return List.of();
        }
        var found = annotations.findByProjectIdAndFindingIdOrderByCreatedAtAsc(projectId, findingId);
        if (found.isEmpty()) {
            return List.of();
        }
        var docIds = found.stream().map(DocumentAnnotation::getDocumentId).collect(Collectors.toSet());
        var documentFolders = new HashMap<UUID, UUID>();
        documents.findAllById(docIds).forEach(d -> {
            if (projectId.equals(d.getProjectId())) {
                documentFolders.put(d.getId(), d.getFolderId());
            }
        });
        return found.stream()
                .filter(a -> visibleFolderIds.contains(documentFolders.get(a.getDocumentId())))
                .toList();
    }

    DocumentAnnotation create(UUID projectId, UUID documentId, int pageNumber, double xPct, double yPct,
            double widthPct, double heightPct, String color, String comment, UUID findingId) {
        var context = access.writableProject(projectId);
        if (!context.isInternal()
                || !context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER, ProjectRole.ANALYST)) {
            throw new AccessDeniedException("Only analysts and managers can create annotations");
        }
        var doc = verifyDocumentExists(projectId, documentId);
        access.folder(context, doc.getFolderId());
        verifyFinding(projectId, findingId);
        validateCoordinates(xPct, yPct, widthPct, heightPct);
        if (pageNumber < 1) {
            throw new InvalidRequestException("pageNumber must be positive");
        }
        var user = currentUser.requireCurrentUser();
        var displayName = user.displayName() != null && !user.displayName().isBlank() ? user.displayName()
                : (user.email() != null ? user.email() : user.username());
        var annotation = new DocumentAnnotation(UUID.randomUUID(), projectId, documentId, pageNumber, xPct, yPct,
                widthPct, heightPct, color, comment, findingId, user.id(), displayName);
        return annotations.save(annotation);
    }

    DocumentAnnotation update(UUID projectId, UUID documentId, UUID annotationId, Double xPct, Double yPct,
            Double widthPct, Double heightPct, String color, String comment, UUID findingId) {
        var context = access.writableProject(projectId);
        if (!context.isInternal()
                || !context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER, ProjectRole.ANALYST)) {
            throw new AccessDeniedException("Only analysts and managers can update annotations");
        }
        var doc = verifyDocumentExists(projectId, documentId);
        access.folder(context, doc.getFolderId());
        var annotation = annotations.findById(annotationId)
                .filter(a -> a.getProjectId().equals(projectId) && a.getDocumentId().equals(documentId))
                .orElseThrow(() -> new ResourceNotFoundException("Annotation", annotationId));
        verifyFinding(projectId, findingId);
        if (xPct != null || yPct != null || widthPct != null || heightPct != null) {
            validateCoordinates(
                    xPct != null ? xPct : annotation.getxPct(),
                    yPct != null ? yPct : annotation.getyPct(),
                    widthPct != null ? widthPct : annotation.getWidthPct(),
                    heightPct != null ? heightPct : annotation.getHeightPct());
        }
        annotation.update(xPct, yPct, widthPct, heightPct, color, comment, findingId);
        return annotations.save(annotation);
    }

    void delete(UUID projectId, UUID documentId, UUID annotationId) {
        var context = access.writableProject(projectId);
        if (!context.isInternal()
                || !context.hasAnyRole(ProjectRole.PARTNER, ProjectRole.PROJECT_MANAGER, ProjectRole.ANALYST)) {
            throw new AccessDeniedException("Only analysts and managers can delete annotations");
        }
        var doc = verifyDocumentExists(projectId, documentId);
        access.folder(context, doc.getFolderId());
        var annotation = annotations.findById(annotationId)
                .filter(a -> a.getProjectId().equals(projectId) && a.getDocumentId().equals(documentId))
                .orElseThrow(() -> new ResourceNotFoundException("Annotation", annotationId));
        annotations.delete(annotation);
    }

    private Document verifyDocumentExists(UUID projectId, UUID documentId) {
        return documents.findById(documentId)
                .filter(d -> d.getProjectId().equals(projectId))
                .orElseThrow(() -> new ResourceNotFoundException("Document", documentId));
    }

    /** An annotation may only point at a finding of its own project that the caller can see (#91). */
    private void verifyFinding(UUID projectId, UUID findingId) {
        if (findingId != null && !findings.visible(projectId, findingId)) {
            throw new InvalidRequestException("The finding does not exist in this project");
        }
    }

    private static void validateCoordinates(double x, double y, double width, double height) {
        if (x < 0 || x > 100 || y < 0 || y > 100 || width <= 0 || width > 100 || height <= 0 || height > 100
                || x + width > 100.01 || y + height > 100.01) {
            throw new InvalidRequestException("Invalid annotation bounding box coordinates");
        }
    }
}
