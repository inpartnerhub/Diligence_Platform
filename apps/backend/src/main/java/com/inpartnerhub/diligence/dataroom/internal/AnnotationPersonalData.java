package com.inpartnerhub.diligence.dataroom.internal;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;

/**
 * Document annotations a user authored, for a data-subject request (#188). The annotations are internal working papers
 * kept as a project record; erasure scrubs the denormalised author name ({@code created_by_name}) to a pseudonym while
 * leaving the note and its {@code created_by} id, so the authorship no longer discloses the person.
 */
@Component
class AnnotationPersonalData implements PersonalDataContributor {

    private final JdbcTemplate jdbc;

    AnnotationPersonalData(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String section() {
        return "documentAnnotations";
    }

    @Override
    public Object export(UUID subjectId) {
        return jdbc.queryForList("SELECT project_id, document_id, page_number, comment, created_at "
                + "FROM dr.document_annotation WHERE created_by = ? ORDER BY created_at DESC", subjectId);
    }

    @Override
    public int erase(UUID subjectId) {
        return jdbc.update("UPDATE dr.document_annotation SET created_by_name = 'Erased user' WHERE created_by = ?",
                subjectId);
    }
}
