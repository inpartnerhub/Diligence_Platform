-- Production hardening: bootstrap-only creator privilege, RLS tightening, tsvector size bound, and audit partition safety.

-- ---------------------------------------------------------------- prj: restrict creator privilege to bootstrap only
CREATE OR REPLACE FUNCTION prj.is_project_creator(p_project_id uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path = pg_catalog, prj, pg_temp AS
$$
SELECT EXISTS (SELECT 1 FROM prj.project p WHERE p.id = p_project_id AND p.created_by = prj.app_user())
    AND NOT EXISTS (SELECT 1 FROM prj.project_member m WHERE m.project_id = p_project_id)
$$;

DROP POLICY project_read ON prj.project;
CREATE POLICY project_read ON prj.project FOR SELECT USING (
    prj.is_system() OR prj.is_project_creator(id)
        OR prj.has_project_role(id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST','CLIENT','TARGET','OBSERVER']));

-- ---------------------------------------------------------------- dr: folder-scoped search index read & upload-scoped version writes
DROP POLICY document_search_index_read ON dr.document_search_index;
CREATE POLICY document_search_index_read ON dr.document_search_index FOR SELECT USING (
    prj.is_system()
        OR prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST','OBSERVER'])
        OR (prj.has_project_role(project_id, ARRAY ['TARGET']) AND dr.has_folder_access(folder_id, false)));

DROP POLICY document_version_write ON dr.document_version;
CREATE POLICY document_version_write ON dr.document_version FOR ALL
    USING (prj.is_system()
        OR EXISTS (SELECT 1 FROM dr.document d
                   WHERE d.id = document_id
                     AND (prj.has_project_role(d.project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
                         OR (prj.has_project_role(d.project_id, ARRAY ['TARGET']) AND dr.has_folder_access(d.folder_id, true)))))
    WITH CHECK (prj.is_system()
        OR EXISTS (SELECT 1 FROM dr.document d
                   WHERE d.id = document_id
                     AND (prj.has_project_role(d.project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
                         OR (prj.has_project_role(d.project_id, ARRAY ['TARGET']) AND dr.has_folder_access(d.folder_id, true)))));

-- ---------------------------------------------------------------- rpt: read-only observer must not write/delete report findings
DROP POLICY report_finding_access ON rpt.report_finding;
CREATE POLICY report_finding_read ON rpt.report_finding FOR SELECT USING (
    prj.is_system() OR prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST','OBSERVER']));
CREATE POLICY report_finding_write ON rpt.report_finding FOR ALL
    USING (prj.is_system() OR prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST']))
    WITH CHECK (prj.is_system() OR prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST']));

-- ---------------------------------------------------------------- dr.document_search_index: bound content fed to tsvector (1 MB limit)
DROP INDEX dr.document_search_index_vector_idx;
ALTER TABLE dr.document_search_index DROP COLUMN search_vector;
ALTER TABLE dr.document_search_index
    ADD COLUMN search_vector TSVECTOR GENERATED ALWAYS AS (
        setweight(to_tsvector('simple', coalesce(name, '')), 'A')
            || setweight(to_tsvector('indonesian', coalesce(name, '')), 'A')
            || setweight(to_tsvector('simple', left(coalesce(content, ''), 200000)), 'B')
            || setweight(to_tsvector('indonesian', left(coalesce(content, ''), 200000)), 'C')
            || setweight(to_tsvector('english', left(coalesce(content, ''), 200000)), 'C')
    ) STORED;
CREATE INDEX document_search_index_vector_idx ON dr.document_search_index USING GIN (search_vector);

-- ---------------------------------------------------------------- audit: default partition, UTC month bounds, and retention guardrails
CREATE TABLE IF NOT EXISTS audit.audit_log_default PARTITION OF audit.audit_log DEFAULT;

CREATE OR REPLACE FUNCTION audit.ensure_partitions() RETURNS void
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, audit, pg_temp AS
$$
DECLARE
    base_month date := date_trunc('month', now() AT TIME ZONE 'UTC')::date;
    offset_m   int;
    m          date;
BEGIN
    FOR offset_m IN 0..2
        LOOP
            m := (base_month + make_interval(months => offset_m))::date;
            EXECUTE format(
                'CREATE TABLE IF NOT EXISTS audit.%I PARTITION OF audit.audit_log FOR VALUES FROM (%L) TO (%L)',
                'audit_log_' || to_char(m, 'YYYYMM'),
                m::timestamp AT TIME ZONE 'UTC',
                (m + interval '1 month')::timestamp AT TIME ZONE 'UTC');
        END LOOP;
END
$$;

CREATE OR REPLACE FUNCTION audit.drop_expired_partitions(p_retention interval) RETURNS integer
    LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog, audit, pg_temp AS
$$
DECLARE
    current_month date        := date_trunc('month', now() AT TIME ZONE 'UTC')::date;
    cutoff        timestamptz := now() - p_retention;
    part          record;
    part_month    date;
    dropped       integer     := 0;
    dropped_names text[]      := '{}';
BEGIN
    IF NOT prj.is_system() THEN
        RAISE EXCEPTION 'audit partition drop requires system role' USING ERRCODE = 'insufficient_privilege';
    END IF;
    IF p_retention IS NULL OR p_retention < interval '365 days' THEN
        RAISE EXCEPTION 'audit retention must be at least 365 days' USING ERRCODE = 'invalid_parameter_value';
    END IF;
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
            IF part_month < current_month
                AND ((part_month + interval '1 month')::timestamp AT TIME ZONE 'UTC') <= cutoff THEN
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

SELECT audit.ensure_partitions();
