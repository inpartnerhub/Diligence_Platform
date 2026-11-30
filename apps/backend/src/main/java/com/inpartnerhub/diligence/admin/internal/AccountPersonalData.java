package com.inpartnerhub.diligence.admin.internal;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.inpartnerhub.diligence.admin.AdminEvents.UserStatusChanged;
import com.inpartnerhub.diligence.admin.IdentityAdminClient;
import com.inpartnerhub.diligence.shared.audit.RequestMetadata;
import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;

/**
 * Account identity for a data-subject request (#188): the {@code adm.user_account} mirror and any pending invitations.
 * Erasure deletes the identity in Keycloak (credentials, e-mail, name, sessions) and pseudonymises the local mirror
 * (which business records reference), so the person can no longer sign in and their name no longer resolves anywhere.
 */
@Component
class AccountPersonalData implements PersonalDataContributor {

    private final JdbcTemplate jdbc;
    private final IdentityAdminClient identity;
    private final ApplicationEventPublisher events;

    AccountPersonalData(JdbcTemplate jdbc, IdentityAdminClient identity, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.identity = identity;
        this.events = events;
    }

    @Override
    public String section() {
        return "account";
    }

    @Override
    public Object export(UUID subjectId) {
        var account = jdbc.queryForList("SELECT email, display_name, global_role, status, locale, mfa_enabled, "
                + "organization_id, last_login_at, created_at FROM adm.user_account WHERE id = ?", subjectId);
        var invitations = jdbc.queryForList(
                "SELECT email, status, created_at FROM adm.invitation WHERE user_id = ?", subjectId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("account", account);
        out.put("invitations", invitations);
        return out;
    }

    @Override
    public int erase(UUID subjectId) {
        identity.deleteUser(subjectId);
        int accounts = jdbc.update("UPDATE adm.user_account SET email = ?, display_name = 'Erased user', "
                + "status = 'DISABLED' WHERE id = ?", "erased-" + subjectId + "@erased.invalid", subjectId);
        int invitations = jdbc.update("DELETE FROM adm.invitation WHERE user_id = ?", subjectId);
        // Refresh the cached account status and audit the disable (the DSR erasure itself is audited by the service).
        events.publishEvent(new UserStatusChanged(subjectId, false, RequestMetadata.capture()));
        return accounts + invitations;
    }
}
