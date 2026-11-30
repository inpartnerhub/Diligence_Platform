package com.inpartnerhub.diligence.audit.internal;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;

/**
 * The subject's entries in the immutable audit log, for a data-subject request (#188). The audit trail is kept under a
 * legal-retention basis and is append-only, so it is exported but never erased; its retention is enforced separately
 * by time-based expiry (#189).
 */
@Component
class AuditReferencePersonalData implements PersonalDataContributor {

    /** Bound the export so a long-lived account cannot return an unbounded result; newest first. */
    private static final int MAX_ENTRIES = 5000;

    private final JdbcTemplate jdbc;

    AuditReferencePersonalData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String section() {
        return "auditTrail";
    }

    @Override
    public Object export(UUID subjectId) {
        return jdbc.queryForList("SELECT occurred_at, action, object_type, object_id, ip_address, user_agent, outcome "
                + "FROM audit.audit_log WHERE user_id = ? ORDER BY occurred_at DESC LIMIT " + MAX_ENTRIES, subjectId);
    }

    @Override
    public int erase(UUID subjectId) {
        return 0; // immutable and legally retained; retention is enforced by time-based expiry (#189)
    }
}
