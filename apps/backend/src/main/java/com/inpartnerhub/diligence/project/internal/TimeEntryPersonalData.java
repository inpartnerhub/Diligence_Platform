package com.inpartnerhub.diligence.project.internal;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;

/**
 * A consultant's recorded time for a data-subject request (#188). Time entries are a billing/engagement record kept
 * under a legal-retention basis, so they are exported but not erased; after the account is pseudonymised they refer to
 * an erased actor.
 */
@Component
class TimeEntryPersonalData implements PersonalDataContributor {

    private final JdbcTemplate jdbc;

    TimeEntryPersonalData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String section() {
        return "timeEntries";
    }

    @Override
    public Object export(UUID subjectId) {
        return jdbc.queryForList("SELECT project_id, workstream_type, entry_date, hours, description, created_at "
                + "FROM prj.time_entry WHERE user_id = ? ORDER BY entry_date DESC", subjectId);
    }

    @Override
    public int erase(UUID subjectId) {
        return 0; // retained as a billing record; the pseudonymised account removes the identity
    }
}
