package com.inpartnerhub.diligence.admin.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.inpartnerhub.diligence.admin.AdminEvents.PersonalDataErased;
import com.inpartnerhub.diligence.admin.AdminEvents.PersonalDataExported;
import com.inpartnerhub.diligence.security.RequiresRecentSignIn;
import com.inpartnerhub.diligence.shared.audit.RequestMetadata;
import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;

/**
 * Data-subject request workflow (UU PDP access and erasure rights, #188). A Super Admin exports all personal data the
 * platform holds about a user, or erases/pseudonymises it where no legal retention applies. Each module contributes
 * through {@link PersonalDataContributor}; this orchestrator never reaches into their internals. Both operations are
 * audited and require a recent MFA sign-in (step-up); data kept for a legal basis (billing time entries, the immutable
 * audit log) is exported but left in place, referring to a pseudonymised actor.
 */
@Service
@Transactional
class DataSubjectRequestService {

    private final List<PersonalDataContributor> contributors;
    private final JdbcTemplate jdbc;
    private final ApplicationEventPublisher events;

    DataSubjectRequestService(List<PersonalDataContributor> contributors, JdbcTemplate jdbc,
            ApplicationEventPublisher events) {
        this.contributors = contributors;
        this.jdbc = jdbc;
        this.events = events;
    }

    @RequiresRecentSignIn("exporting a user's personal data")
    Map<String, Object> export(UUID subjectId) {
        runAsSystem();
        requireSubject(subjectId);
        var export = new LinkedHashMap<String, Object>();
        contributors.forEach(contributor -> export.put(contributor.section(), contributor.export(subjectId)));
        events.publishEvent(new PersonalDataExported(subjectId, RequestMetadata.capture()));
        return export;
    }

    @RequiresRecentSignIn("erasing a user's personal data")
    Map<String, Integer> erase(UUID subjectId) {
        runAsSystem();
        requireSubject(subjectId);
        var erased = new LinkedHashMap<String, Integer>();
        contributors.forEach(contributor -> erased.put(contributor.section(), contributor.erase(subjectId)));
        events.publishEvent(new PersonalDataErased(subjectId, RequestMetadata.capture()));
        return erased;
    }

    private void requireSubject(UUID subjectId) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM adm.user_account WHERE id = ?", Integer.class,
                subjectId);
        if (count == null || count == 0) {
            throw new ResourceNotFoundException("User", subjectId);
        }
    }

    /**
     * A data-subject request crosses users, so this Super-Admin-gated, stepped-up and audited transaction runs in the
     * row-level-security {@code system} context: each module can then read and erase the subject's data regardless of
     * its per-user policies. The setting is transaction-local and vanishes on commit (V5 / RowLevelSecurityTransactionManager).
     */
    private void runAsSystem() {
        jdbc.execute("SELECT set_config('app.role', 'system', true)");
    }
}
