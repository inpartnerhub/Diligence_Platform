-- #189 (AUD-20 / PDP §11): give audit.audit_log an enforced retention without weakening its immutability.
-- The log is append-only (insert-only grants + triggers rejecting UPDATE/DELETE/TRUNCATE), so rows can never be
-- deleted, and it grew without bound. Range-partition it by month: expiring a period becomes a DROP of a whole month
-- partition (DDL), never an UPDATE/DELETE/TRUNCATE of live rows, so the append-only guarantee for retained data holds.
-- The drop is done by a privileged (SECURITY DEFINER) function that is itself audited, invoked by a scheduled job.
--
-- Note for a large existing production table: the single-transaction copy below is fine for an early-stage log; on a
-- big table, copy out of band instead (same pattern as V202611111300's CONCURRENTLY note).

-- 1. Set the existing table aside; free its index/constraint names for the new parent (it is dropped at the end).
ALTER TABLE audit.audit_log RENAME TO audit_log_legacy;
DROP INDEX IF EXISTS audit.audit_log_occurred_idx, audit.audit_log_user_idx, audit.audit_log_object_idx,
    audit.audit_log_action_idx, audit.audit_log_object_id_idx;
ALTER TABLE audit.audit_log_legacy DROP CONSTRAINT audit_log_pkey;

-- 2. New partitioned parent. The partition key (occurred_at) must be part of the primary key.
CREATE TABLE audit.audit_log
(
    id          UUID        NOT NULL DEFAULT gen_random_uuid(),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    user_id     UUID,
    action      TEXT        NOT NULL,
    object_type TEXT        NOT NULL,
    object_id   TEXT,
    ip_address  TEXT,
    user_agent  TEXT,
    outcome     TEXT        NOT NULL CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILURE')),
    details     JSONB       NOT NULL DEFAULT '{}'::jsonb,
    PRIMARY KEY (id, occurred_at)
) PARTITION BY RANGE (occurred_at);

-- Indexes on the parent become partitioned indexes and propagate to every (future) partition.
CREATE INDEX audit_log_occurred_idx ON audit.audit_log (occurred_at DESC);
CREATE INDEX audit_log_user_idx ON audit.audit_log (user_id, occurred_at DESC);
CREATE INDEX audit_log_object_idx ON audit.audit_log (object_type, object_id, occurred_at DESC);
CREATE INDEX audit_log_action_idx ON audit.audit_log (action, occurred_at DESC);
CREATE INDEX audit_log_object_id_idx ON audit.audit_log (object_id, occurred_at DESC);

-- Append-only: the row trigger on the parent propagates to all partitions; the truncate trigger guards the parent.
CREATE TRIGGER audit_log_no_update_delete
    BEFORE UPDATE OR DELETE ON audit.audit_log
    FOR EACH ROW EXECUTE FUNCTION audit.reject_modification();
CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON audit.audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION audit.reject_modification();

-- 3. Partition maintenance, owner-privileged and name-constrained so the runtime role can invoke but not misuse them.
-- Creates the current and next month's partitions (called on a schedule so the next month always exists in advance).
CREATE FUNCTION audit.ensure_partitions() RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, audit, pg_temp AS
$$
DECLARE
    m date;
BEGIN
    FOREACH m IN ARRAY ARRAY [date_trunc('month', now())::date, (date_trunc('month', now()) + interval '1 month')::date]
        LOOP
            EXECUTE format(
                'CREATE TABLE IF NOT EXISTS audit.%I PARTITION OF audit.audit_log FOR VALUES FROM (%L) TO (%L)',
                'audit_log_' || to_char(m, 'YYYYMM'), m::timestamptz, (m + interval '1 month')::timestamptz);
        END LOOP;
END
$$;
REVOKE ALL ON FUNCTION audit.ensure_partitions() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION audit.ensure_partitions() TO diligence_app;

-- Drops every month partition whose whole range is older than now() - p_retention, and records the drop in the log
-- itself. DROP of a partition is DDL, so it never trips the append-only triggers; the name pattern stops it touching
-- anything but audit_log month partitions.
CREATE FUNCTION audit.drop_expired_partitions(p_retention interval) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, audit, pg_temp AS
$$
DECLARE
    cutoff        timestamptz := now() - p_retention;
    part          record;
    part_month    date;
    dropped       integer     := 0;
    dropped_names text[]      := '{}';
BEGIN
    FOR part IN
        SELECT c.relname
        FROM pg_inherits i
                 JOIN pg_class c ON c.oid = i.inhrelid
                 JOIN pg_class p ON p.oid = i.inhparent
                 JOIN pg_namespace n ON n.oid = p.relnamespace
        WHERE n.nspname = 'audit'
          AND p.relname = 'audit_log'
          AND c.relname ~ '^audit_log_[0-9]{6}$'
        LOOP
            part_month := to_date(right(part.relname, 6), 'YYYYMM');
            IF (part_month + interval '1 month') <= cutoff THEN
                EXECUTE format('DROP TABLE audit.%I', part.relname);
                dropped := dropped + 1;
                dropped_names := dropped_names || part.relname;
            END IF;
        END LOOP;
    IF dropped > 0 THEN
        INSERT INTO audit.audit_log (occurred_at, user_id, action, object_type, object_id, outcome, details)
        VALUES (now(), NULL, 'audit.partitions-dropped', 'audit_log', NULL, 'SUCCESS',
                jsonb_build_object('retention', p_retention::text, 'cutoff', cutoff, 'dropped', dropped_names));
    END IF;
    RETURN dropped;
END
$$;
REVOKE ALL ON FUNCTION audit.drop_expired_partitions(interval) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION audit.drop_expired_partitions(interval) TO diligence_app;

-- 4. Create the partitions covering existing rows (plus current/next), copy the data, drop the old table.
SELECT audit.ensure_partitions();
DO
$$
    DECLARE
        m   date;
        max date;
    BEGIN
        SELECT date_trunc('month', min(occurred_at))::date,
               date_trunc('month', max(occurred_at))::date
        INTO m, max
        FROM audit.audit_log_legacy;
        WHILE m IS NOT NULL AND m <= max
            LOOP
                EXECUTE format(
                    'CREATE TABLE IF NOT EXISTS audit.%I PARTITION OF audit.audit_log FOR VALUES FROM (%L) TO (%L)',
                    'audit_log_' || to_char(m, 'YYYYMM'), m::timestamptz, (m + interval '1 month')::timestamptz);
                m := m + interval '1 month';
            END LOOP;
    END
$$;
INSERT INTO audit.audit_log (id, occurred_at, user_id, action, object_type, object_id, ip_address, user_agent,
                             outcome, details)
SELECT id, occurred_at, user_id, action, object_type, object_id, ip_address, user_agent, outcome, details
FROM audit.audit_log_legacy;
DROP TABLE audit.audit_log_legacy;
