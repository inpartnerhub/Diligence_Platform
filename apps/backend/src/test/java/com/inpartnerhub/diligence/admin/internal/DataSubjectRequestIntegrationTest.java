package com.inpartnerhub.diligence.admin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.inpartnerhub.diligence.TestContainersConfiguration;
import com.inpartnerhub.diligence.admin.IdentityAdminClient;
import com.inpartnerhub.diligence.security.Role;

/**
 * #188 against PostgreSQL with row-level security: a Super Admin exports a user's personal data across modules and
 * erases/pseudonymises it where no legal retention applies, while the immutable audit log and billing time entries
 * stay. The request crosses users, so the service runs in the RLS system context; Keycloak is mocked.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:0/realms/test",
        "spring.cache.type=none",
        "diligence.identity.admin-client-secret=test-only"
})
@Import(TestContainersConfiguration.class)
class DataSubjectRequestIntegrationTest {

    @Autowired
    DataSubjectRequestService service;

    @MockitoBean
    IdentityAdminClient identity;

    /** The schema owner's connection: seeds and checks data outside row-level security (#177). */
    JdbcTemplate jdbc;

    @Autowired
    void ownerDatabase(TestContainersConfiguration.OwnerDatabase owner) {
        jdbc = owner.jdbc();
    }

    private final UUID subject = UUID.randomUUID();
    private final UUID admin = UUID.randomUUID();

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void exportsAcrossModulesThenErasesWhereNoLegalRetentionApplies() {
        seedSubjectWithDataInEveryModule();
        signInAsSteppedUpSuperAdmin();

        var export = service.export(subject);

        assertThat(export).containsKeys("account", "notifications", "timeEntries", "documentAnnotations", "auditTrail");
        assertThat((Map<String, Object>) export.get("account")).containsKeys("account", "invitations");
        assertThat((List<?>) export.get("notifications")).hasSize(1);
        assertThat((List<?>) export.get("documentAnnotations")).hasSize(1);
        assertThat((List<?>) export.get("timeEntries")).hasSize(1);
        assertThat((List<?>) export.get("auditTrail")).isNotEmpty();

        var erased = service.erase(subject);

        // Pseudonymised / deleted where no legal retention applies; retained records report 0.
        assertThat(erased.get("account")).isEqualTo(1);
        assertThat(erased.get("notifications")).isEqualTo(1);
        assertThat(erased.get("documentAnnotations")).isEqualTo(1);
        assertThat(erased.get("timeEntries")).isZero();
        assertThat(erased.get("auditTrail")).isZero();

        verify(identity).deleteUser(subject);

        // Account identity pseudonymised and disabled in the local mirror.
        var account = jdbc.queryForMap("SELECT email, display_name, status FROM adm.user_account WHERE id = ?", subject);
        assertThat((String) account.get("email")).startsWith("erased-").endsWith("@erased.invalid");
        assertThat(account).containsEntry("display_name", "Erased user").containsEntry("status", "DISABLED");
        // Transient data gone; the denormalised annotation author scrubbed.
        assertThat(count("SELECT count(*) FROM ntf.notification WHERE user_id = ?")).isZero();
        assertThat(jdbc.queryForObject("SELECT created_by_name FROM dr.document_annotation WHERE created_by = ?",
                String.class, subject)).isEqualTo("Erased user");
        // Legally retained records stay.
        assertThat(count("SELECT count(*) FROM prj.time_entry WHERE user_id = ?")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit.audit_log WHERE user_id = ?")).isEqualTo(1);
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, subject);
    }

    private void seedSubjectWithDataInEveryModule() {
        jdbc.update("INSERT INTO adm.user_account (id, email, display_name, global_role, status) "
                + "VALUES (?, ?, 'Subject Name', 'ANALYST', 'ACTIVE')", subject, "subject@example.com");

        var project = UUID.randomUUID();
        jdbc.update("INSERT INTO prj.project (id, code, name, client_organization_id, target_organization_id, "
                + "created_by) VALUES (?, ?, 'P', ?, ?, ?)", project, "DSR-" + project, UUID.randomUUID(),
                UUID.randomUUID(), admin);
        var folder = UUID.randomUUID();
        jdbc.update("INSERT INTO dr.folder (id, project_id, name) VALUES (?, ?, 'Contracts')", folder, project);
        var document = UUID.randomUUID();
        jdbc.update("INSERT INTO dr.document (id, project_id, folder_id, name, content_type, size_bytes, sha256, "
                + "scan_status, created_by) VALUES (?, ?, ?, 'd.pdf', 'application/pdf', 1, 'h', 'CLEAN', ?)",
                document, project, folder, admin);
        jdbc.update("INSERT INTO dr.document_annotation (id, project_id, document_id, page_number, x_pct, y_pct, "
                + "width_pct, height_pct, created_by, created_by_name) VALUES (?, ?, ?, 1, 1, 1, 1, 1, ?, 'Subject Name')",
                UUID.randomUUID(), project, document, subject);
        jdbc.update("INSERT INTO prj.time_entry (id, project_id, workstream_type, user_id, entry_date, hours) "
                + "VALUES (?, ?, 'LEGAL', ?, current_date, 1.5)", UUID.randomUUID(), project, subject);
        jdbc.update("INSERT INTO ntf.notification (id, user_id, notification_type) VALUES (?, ?, 'test.note')",
                UUID.randomUUID(), subject);
        jdbc.update("INSERT INTO audit.audit_log (id, user_id, action, object_type, outcome) "
                + "VALUES (?, ?, 'test.audit', 'user', 'SUCCESS')", UUID.randomUUID(), subject);
    }

    private void signInAsSteppedUpSuperAdmin() {
        var jwt = Jwt.withTokenValue("test").header("alg", "none").subject(admin.toString())
                .claim("auth_time", Instant.now()).claim("amr", List.of("pwd", "otp")).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                List.of(new SimpleGrantedAuthority(Role.SUPER_ADMIN.authority())), admin.toString()));
    }
}
