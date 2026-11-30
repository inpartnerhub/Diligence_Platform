package com.inpartnerhub.diligence.shared.pdp;

import java.util.UUID;

/**
 * A module's contribution to a data-subject request (UU PDP access and erasure rights, #188). Each module that holds
 * personal data keyed to a user implements this in its own {@code internal} package and reads/writes only its own
 * schema; the admin module orchestrates the request across all contributors without reaching into them. The
 * orchestrator runs the request in the row-level-security {@code system} context, because it crosses users.
 */
public interface PersonalDataContributor {

    /** Stable key for this module's section in the export, e.g. {@code "account"}. */
    String section();

    /** The personal data this module holds about the subject, as a JSON-serialisable structure (never {@code null}). */
    Object export(UUID subjectId);

    /**
     * Pseudonymise or delete the subject's personal data that is not under legal retention, and return the number of
     * records affected. Data kept for a legal basis (billing time entries, the immutable audit log) is left in place,
     * now referring to a pseudonymised actor, and returns {@code 0}.
     */
    int erase(UUID subjectId);
}
