-- #278: defence in depth for the document annotation workstream scope. The service layer (DataRoomAccess) already
-- limits an internal analyst to the folders of their assigned workstreams, but the row-level-security read policies on
-- dr.document_annotation and dr.document_clause only checked the project role, so an analyst restricted to a subset of
-- a project's workstreams could still read annotation notes / finding links and extracted clauses of documents in
-- workstreams they are not assigned to if the service check were ever bypassed. Teach the database the same rule.

-- Whether the current caller covers the workstream of the given document's folder. Mirrors
-- ProjectDirectory.ProjectContext.coversWorkstream: a folder's effective workstream is its own or the nearest
-- ancestor's; managers (PARTNER/PROJECT_MANAGER) and members not scoped to a workstream cover every workstream; a
-- workstream-scoped member covers only the workstreams of their active memberships. SECURITY DEFINER so it reads the
-- folder tree and project_member as the owner, avoiding row-level-security recursion on dr.document / dr.folder.
CREATE FUNCTION dr.covers_document_workstream(p_document_id uuid) RETURNS boolean
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path = pg_catalog, dr, pg_temp AS
$$
WITH RECURSIVE chain (id, parent_id, workstream_id, depth) AS (
    SELECT f.id, f.parent_id, f.workstream_id, 0
    FROM dr.folder f
    WHERE f.id = (SELECT d.folder_id FROM dr.document d WHERE d.id = p_document_id)
    UNION ALL
    SELECT f.id, f.parent_id, f.workstream_id, c.depth + 1
    FROM dr.folder f
             JOIN chain c ON f.id = c.parent_id
),
effective AS (
    SELECT workstream_id FROM chain WHERE workstream_id IS NOT NULL ORDER BY depth LIMIT 1
)
SELECT prj.is_system()
    -- The folder chain carries no workstream: the document is not workstream-specific, so every team member covers it.
    OR NOT EXISTS (SELECT 1 FROM effective)
    OR EXISTS (
        SELECT 1
        FROM prj.project_member m
        WHERE m.project_id = (SELECT d.project_id FROM dr.document d WHERE d.id = p_document_id)
          AND m.user_id = prj.app_user()
          AND (m.access_expires_at IS NULL OR m.access_expires_at > now())
          AND (m.project_role IN ('PARTNER', 'PROJECT_MANAGER')      -- managers cover every workstream (canManage)
            OR m.workstream_id IS NULL                               -- a membership not scoped to a workstream covers all
            OR m.workstream_id = (SELECT workstream_id FROM effective)))
$$;
REVOKE ALL ON FUNCTION dr.covers_document_workstream(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dr.covers_document_workstream(uuid) TO diligence_app;

-- Annotations and extracted clauses are visible to the internal team, now also bounded by the caller's workstreams.
-- The workstream predicate goes on both the read policy and the FOR ALL write policy: a FOR ALL policy also applies to
-- SELECT, and permissive policies are OR-ed, so the read restriction would be defeated by the write policy's USING
-- clause unless it carries the same bound. Constraining the write policy additionally stops a workstream-scoped
-- analyst from inserting or editing annotations/clauses outside their workstreams at the database, mirroring the
-- service-layer access.folder() check on create/update/delete.
DROP POLICY document_annotation_read ON dr.document_annotation;
CREATE POLICY document_annotation_read ON dr.document_annotation FOR SELECT USING (
    prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST','OBSERVER'])
            AND dr.covers_document_workstream(document_id)));
DROP POLICY document_annotation_write ON dr.document_annotation;
CREATE POLICY document_annotation_write ON dr.document_annotation FOR ALL
    USING (prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
            AND dr.covers_document_workstream(document_id)))
    WITH CHECK (prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
            AND dr.covers_document_workstream(document_id)));

DROP POLICY document_clause_read ON dr.document_clause;
CREATE POLICY document_clause_read ON dr.document_clause FOR SELECT USING (
    prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST','OBSERVER'])
            AND dr.covers_document_workstream(document_id)));
DROP POLICY document_clause_write ON dr.document_clause;
CREATE POLICY document_clause_write ON dr.document_clause FOR ALL
    USING (prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
            AND dr.covers_document_workstream(document_id)))
    WITH CHECK (prj.is_system()
        OR (prj.has_project_role(project_id, ARRAY ['PARTNER','PROJECT_MANAGER','ANALYST'])
            AND dr.covers_document_workstream(document_id)));
