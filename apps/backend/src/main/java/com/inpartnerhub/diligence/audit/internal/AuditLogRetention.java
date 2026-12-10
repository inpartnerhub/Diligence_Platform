package com.inpartnerhub.diligence.audit.internal;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;

/**
 * Enforces the audit-log retention (#189, PDP §11). The log is append-only — entries can never be deleted — so it is
 * partitioned by month and this job drops whole month partitions older than {@code diligence.audit.retention} while
 * keeping the current and next month's partitions in place. Both steps go through audit's SECURITY DEFINER maintenance
 * functions ({@code audit.ensure_partitions}, {@code audit.drop_expired_partitions}); the drop records itself in the
 * log. Runs on one replica (ShedLock), without a signed-in user (the RLS system context).
 */
@Component
class AuditLogRetention {

    private static final Logger log = LoggerFactory.getLogger(AuditLogRetention.class);

    private final JdbcTemplate jdbc;
    private final AuditProperties properties;
    private final TransactionTemplate transactions;

    AuditLogRetention(JdbcTemplate jdbc, AuditProperties properties, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensurePartitionsOnStartup() {
        transactions.executeWithoutResult(status -> jdbc.execute("SELECT audit.ensure_partitions()"));
    }

    @Scheduled(cron = "${diligence.audit.partition-maintenance-cron:0 15 3 * * *}",
            zone = "${diligence.audit.zone:Asia/Jakarta}")
    @SchedulerLock(name = "audit-log-retention", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    @Transactional
    public void maintainPartitions() {
        jdbc.execute("SELECT audit.ensure_partitions()");
        String retention = properties.retention().toDays() + " days";
        Integer dropped = jdbc.queryForObject("SELECT audit.drop_expired_partitions(CAST(? AS interval))",
                Integer.class, retention);
        if (dropped != null && dropped > 0) {
            log.info("Dropped {} expired audit-log partition(s) older than {}", dropped, retention);
        }
    }
}
