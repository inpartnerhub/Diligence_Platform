package com.inpartnerhub.diligence.dataroom.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import com.inpartnerhub.diligence.TestContainersConfiguration;

/**
 * #278 defence in depth: the row-level-security read policies on {@code dr.document_annotation} and
 * {@code dr.document_clause} bind an internal analyst to the workstreams of their project memberships, independently of
 * the service layer. An analyst assigned to one workstream must not read annotations or extracted clauses of documents
 * in another workstream, while managers (and analysts not scoped to a workstream) still see everything.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:0/realms/test",
        "spring.cache.type=none",
        "diligence.identity.admin-client-secret=test-only"
})
@Import(TestContainersConfiguration.class)
class DocumentAnnotationWorkstreamRlsIntegrationTest {

    /** The runtime {@code diligence_app} connection, subject to row-level security. */
    @Autowired
    JdbcTemplate app;

    /** The schema owner's connection: seeds data outside row-level security (#177). */
    JdbcTemplate owner;

    @Autowired
    void ownerDatabase(TestContainersConfiguration.OwnerDatabase database) {
        owner = database.jdbc();
    }

    private final UUID project = UUID.randomUUID();
    private final UUID legal = UUID.randomUUID();      // the workstream the analyst is assigned to
    private final UUID financial = UUID.randomUUID();  // a workstream the analyst is NOT assigned to
    private final UUID docLegal = UUID.randomUUID();
    private final UUID docFinancial = UUID.randomUUID();
    private final UUID analyst = UUID.randomUUID();     // scoped to the legal workstream only
    private final UUID manager = UUID.randomUUID();     // project manager, covers every workstream

    @BeforeEach
    void seed() {
        owner.update("insert into prj.project (id, code, name, client_organization_id, target_organization_id, "
                + "created_by) values (?, ?, 'P', ?, ?, ?)", project, "WS-" + project, UUID.randomUUID(),
                UUID.randomUUID(), manager);
        owner.update("insert into prj.workstream (id, project_id, type) values (?, ?, 'LEGAL')", legal, project);
        owner.update("insert into prj.workstream (id, project_id, type) values (?, ?, 'FINANCIAL')", financial, project);
        owner.update("insert into prj.project_member (id, project_id, user_id, project_role, workstream_id) "
                + "values (?, ?, ?, 'ANALYST', ?)", UUID.randomUUID(), project, analyst, legal);
        owner.update("insert into prj.project_member (id, project_id, user_id, project_role) "
                + "values (?, ?, ?, 'PROJECT_MANAGER')", UUID.randomUUID(), project, manager);

        seedDocumentWithAnnotationAndClause(docLegal, legal);
        seedDocumentWithAnnotationAndClause(docFinancial, financial);
    }

    private void seedDocumentWithAnnotationAndClause(UUID documentId, UUID workstream) {
        var folder = UUID.randomUUID();
        owner.update("insert into dr.folder (id, project_id, name, workstream_id) values (?, ?, ?, ?)",
                folder, project, "folder-" + folder, workstream);
        owner.update("insert into dr.document (id, project_id, folder_id, name, content_type, size_bytes, sha256, "
                + "scan_status, created_by) values (?, ?, ?, ?, 'application/pdf', 1, 'h', 'CLEAN', ?)",
                documentId, project, folder, "doc-" + documentId + ".pdf", manager);
        var version = UUID.randomUUID();
        owner.update("insert into dr.document_version (id, document_id, project_id, version_number, object_key, "
                + "file_name, content_type, size_bytes, sha256, uploaded_by, scan_status) "
                + "values (?, ?, ?, 1, 'k', 'f.pdf', 'application/pdf', 1, 'h', ?, 'CLEAN')",
                version, documentId, project, manager);
        owner.update("update dr.document set current_version_id = ? where id = ?", version, documentId);
        owner.update("insert into dr.document_annotation (id, project_id, document_id, page_number, x_pct, y_pct, "
                + "width_pct, height_pct, created_by) values (?, ?, ?, 1, 1, 1, 1, 1, ?)",
                UUID.randomUUID(), project, documentId, manager);
        owner.update("insert into dr.document_clause (id, project_id, document_id, version_id, clause_type, "
                + "page_number, extracted_text) values (?, ?, ?, ?, 'TERMINATION', 1, 't')",
                UUID.randomUUID(), project, documentId, version);
    }

    @Test
    void analystSeesOnlyAnnotationsAndClausesOfTheirWorkstream() {
        // Positive control: the analyst does see the content of their own (legal) workstream.
        assertThat(countAs(analyst, "analyst", "dr.document_annotation")).isEqualTo(1);
        assertThat(countAs(analyst, "analyst", "dr.document_clause")).isEqualTo(1);
        // The financial-workstream content is hidden by the policy even by its own id.
        assertThat(countAs(analyst, "analyst", "dr.document_annotation where document_id = '" + docFinancial + "'"))
                .isZero();
        assertThat(countAs(analyst, "analyst", "dr.document_clause where document_id = '" + docFinancial + "'"))
                .isZero();
    }

    @Test
    void managersSeeEveryWorkstream() {
        assertThat(countAs(manager, "project_manager", "dr.document_annotation")).isEqualTo(2);
        assertThat(countAs(manager, "project_manager", "dr.document_clause")).isEqualTo(2);
    }

    /** Count rows from the given table/predicate as the member, in one transaction with the RLS context set. */
    private long countAs(UUID user, String role, String from) {
        return app.execute((ConnectionCallback<Long>) con -> {
            var previousAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try (var statement = con.createStatement()) {
                statement.execute("select set_config('app.user_id', '" + user + "', true), "
                        + "set_config('app.role', '" + role + "', true)");
                try (var rs = statement.executeQuery("select count(*) from " + from)) {
                    rs.next();
                    return rs.getLong(1);
                }
            } finally {
                con.rollback();
                con.setAutoCommit(previousAutoCommit);
            }
        });
    }
}
