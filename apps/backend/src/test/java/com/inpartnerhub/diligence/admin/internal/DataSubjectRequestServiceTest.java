package com.inpartnerhub.diligence.admin.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;

import com.inpartnerhub.diligence.admin.AdminEvents.PersonalDataErased;
import com.inpartnerhub.diligence.admin.AdminEvents.PersonalDataExported;
import com.inpartnerhub.diligence.shared.pdp.PersonalDataContributor;
import com.inpartnerhub.diligence.shared.web.ResourceNotFoundException;

class DataSubjectRequestServiceTest {

    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final PersonalDataContributor account = contributor("account", "identity", 1);
    private final PersonalDataContributor notifications = contributor("notifications", List.of(), 2);
    private final DataSubjectRequestService service =
            new DataSubjectRequestService(List.of(account, notifications), jdbc, events);

    private final UUID subject = UUID.randomUUID();

    @Test
    void exportAggregatesEverySectionAndIsAudited() {
        subjectExists();

        var export = service.export(subject);

        assertThat(export).containsEntry("account", "identity").containsEntry("notifications", List.of());
        verify(events).publishEvent(any(PersonalDataExported.class));
    }

    @Test
    void eraseSumsEachContributorAndIsAudited() {
        subjectExists();

        var erased = service.erase(subject);

        assertThat(erased).containsEntry("account", 1).containsEntry("notifications", 2);
        verify(events).publishEvent(any(PersonalDataErased.class));
    }

    @Test
    void refusesAnUnknownSubject() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);

        assertThatThrownBy(() -> service.export(subject)).isInstanceOf(ResourceNotFoundException.class);
    }

    private void subjectExists() {
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);
    }

    private static PersonalDataContributor contributor(String section, Object exported, int erased) {
        var contributor = mock(PersonalDataContributor.class);
        when(contributor.section()).thenReturn(section);
        when(contributor.export(any())).thenReturn(exported);
        when(contributor.erase(any())).thenReturn(erased);
        return contributor;
    }
}
