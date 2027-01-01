DO $$
BEGIN
    IF (SELECT count(*) FROM pg_roles WHERE rolname IN ('sf_runtime','sf_rotator')
        AND NOT (rolsuper OR rolcreatedb OR rolcreaterole OR rolreplication OR rolbypassrls)) <> 2
        OR NOT has_table_privilege('sf_runtime', 'site_policy', 'SELECT')
        OR has_table_privilege('sf_runtime', 'site_policy', 'INSERT,UPDATE,DELETE,TRUNCATE')
        OR has_table_privilege('sf_rotator', 'site_policy', 'SELECT,INSERT,UPDATE,DELETE')
        OR has_column_privilege('sf_runtime', 'audit_event', 'policy_reason', 'UPDATE')
        OR has_schema_privilege('sf_runtime', 'public', 'CREATE')
        OR has_table_privilege('sf_runtime', 'audit_event', 'DELETE,TRUNCATE')
        OR has_column_privilege('sf_runtime', 'audit_event', 'actor', 'UPDATE')
        OR has_function_privilege('sf_runtime', 'public.rotate_runtime(text)', 'EXECUTE')
        OR has_table_privilege('sf_rotator', 'audit_event', 'SELECT,INSERT,UPDATE,DELETE')
        OR NOT has_function_privilege('sf_rotator', 'public.rotate_runtime(text)', 'EXECUTE')
    THEN RAISE EXCEPTION 'Unexpected application or rotation privileges';
    END IF;
    RAISE NOTICE 'OK: database privileges separated';
END $$;
