package com.inpartnerhub.diligence.audit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import com.inpartnerhub.diligence.TestContainersConfiguration;

/**
 * #189: the append-only audit log is partitioned by month and expired month partitions are dropped, so retained rows
 * keep their immutability (dropping a whole partition is DDL, never an UPDATE/DELETE/TRUNCATE of live rows). The job
 * also records the drop in the log and keeps the current/next month's partitions in place.
 */
@Tag("integration")
@SpringBootTest(properties = {
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:0/realms/test",
        "spring.cache.type=none",
        "diligence.identity.admin-client-secret=test-only",
        "diligence.audit.retention=P1095D"
})
@Import(TestContainersConfiguration.class)
class AuditLogRetentionIntegrationTest {

    private static final DateTimeFormatter YYYYMM = DateTimeFormatter.ofPattern("yyyyMM");

    @Autowired
    AuditLogRetention retention;

    /** The schema owner's connection: seeds and checks data outside row-level security (#177). */
    JdbcTemplate jdbc;

    @Autowired
    void ownerDatabase(TestContainersConfiguration.OwnerDatabase owner) {
        jdbc = owner.jdbc();
    }

    @Test
    void dropsPartitionsOlderThanTheRetentionPeriodAndKeepsRecentOnes() {
        // A month well beyond the 3-year retention: create its partition and an entry in it.
        var expiredMonth = YearMonth.now().minusYears(4);
        createPartition(expiredMonth);
        var expired = entryAt(expiredMonth.atDay(15).atStartOfDay().toInstant(ZoneOffset.UTC), "test.expired-entry");
        var recent = entryAt(YearMonth.now().atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC), "test.recent-entry");

        retention.maintainPartitions();

        assertThat(partitionExists(expiredMonth)).as("expired month partition dropped").isFalse();
        assertThat(exists(expired)).as("expired entry gone with its partition").isFalse();
        assertThat(exists(recent)).as("recent entry kept").isTrue();
        assertThat(countByAction("audit.partitions-dropped")).as("the drop records itself").isPositive();
        // The current and next month's partitions are always present afterwards.
        assertThat(partitionExists(YearMonth.now())).isTrue();
        assertThat(partitionExists(YearMonth.now().plusMonths(1))).isTrue();
    }

    private void createPartition(YearMonth month) {
        var name = "audit_log_" + month.format(YYYYMM);
        jdbc.execute("CREATE TABLE IF NOT EXISTS audit." + name + " PARTITION OF audit.audit_log FOR VALUES FROM ('"
                + month.atDay(1) + " 00:00:00+00') TO ('" + month.plusMonths(1).atDay(1) + " 00:00:00+00')");
    }

    private UUID entryAt(java.time.Instant occurredAt, String action) {
        var id = UUID.randomUUID();
        jdbc.update("insert into audit.audit_log (id, occurred_at, action, object_type, outcome) "
                + "values (?, ?, ?, 'test', 'SUCCESS')", id, Timestamp.from(occurredAt), action);
        return id;
    }

    private boolean exists(UUID id) {
        return jdbc.queryForObject("select count(*) from audit.audit_log where id = ?", Integer.class, id) > 0;
    }

    private int countByAction(String action) {
        return jdbc.queryForObject("select count(*) from audit.audit_log where action = ?", Integer.class, action);
    }

    private boolean partitionExists(YearMonth month) {
        return jdbc.queryForObject("select count(*) from pg_inherits i join pg_class c on c.oid = i.inhrelid "
                + "join pg_class p on p.oid = i.inhparent where p.relname = 'audit_log' and c.relname = ?",
                Integer.class, "audit_log_" + month.format(YYYYMM)) > 0;
    }
}
