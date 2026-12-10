package com.inpartnerhub.diligence.audit.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param retention how long audit-log month partitions are kept before the scheduled job ({@link AuditLogRetention})
 *                  drops them (#189, PDP §11). Three years when not set. The log is append-only, so dropping a whole
 *                  expired month partition is the only way entries ever leave it, and it never weakens the immutability
 *                  of retained rows.
 */
@ConfigurationProperties("diligence.audit")
record AuditProperties(Duration retention) {

    static final Duration DEFAULT_RETENTION = Duration.ofDays(1095);
    static final Duration MINIMUM_RETENTION = Duration.ofDays(365);

    AuditProperties {
        if (retention == null || retention.isNegative() || retention.isZero()) {
            retention = DEFAULT_RETENTION;
        } else if (retention.compareTo(MINIMUM_RETENTION) < 0) {
            throw new IllegalArgumentException(
                    "diligence.audit.retention must be at least 365 days, got " + retention);
        }
    }
}
