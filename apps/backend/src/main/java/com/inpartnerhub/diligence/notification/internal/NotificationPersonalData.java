package com.inpartnerhub.diligence.notification.internal;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;

/**
 * In-app notifications and notification preferences for a data-subject request (#188). These are transient personal
 * data with no legal-retention basis, so erasure deletes them outright.
 */
@Component
class NotificationPersonalData implements PersonalDataContributor {

    private final JdbcTemplate jdbc;

    NotificationPersonalData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String section() {
        return "notifications";
    }

    @Override
    public Object export(UUID subjectId) {
        return jdbc.queryForList("SELECT notification_type, project_id, link, created_at, read_at "
                + "FROM ntf.notification WHERE user_id = ? ORDER BY created_at DESC", subjectId);
    }

    @Override
    public int erase(UUID subjectId) {
        return jdbc.update("DELETE FROM ntf.notification WHERE user_id = ?", subjectId)
                + jdbc.update("DELETE FROM ntf.notification_preference WHERE user_id = ?", subjectId);
    }
}
