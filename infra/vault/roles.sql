-- Executed as schema owner, in the same transaction as schema.sql.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='sf_runtime') THEN
        CREATE ROLE sf_runtime LOGIN NOINHERIT;
    END IF;
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname='sf_rotator') THEN
        CREATE ROLE sf_rotator LOGIN NOINHERIT;
    END IF;
END $$;
\getenv rotator ROTATOR_PASSWORD
ALTER ROLE sf_rotator PASSWORD :'rotator';

-- Only this fixed account can be rotated. Neither login needs CREATEROLE.
CREATE OR REPLACE FUNCTION public.rotate_runtime(new_password text)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    EXECUTE format('ALTER ROLE sf_runtime PASSWORD %L', new_password);
END $$;
REVOKE ALL ON FUNCTION public.rotate_runtime(text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.rotate_runtime(text) TO sf_rotator;

GRANT SELECT, INSERT, UPDATE(state, expires_at, open_owner) ON access_request TO sf_runtime;
GRANT SELECT, INSERT, UPDATE(attempts, next_attempt_at, published_at, projected_at, duplicates)
    ON audit_event TO sf_runtime;
GRANT SELECT, INSERT, UPDATE(hits) ON audit_totals TO sf_runtime;
GRANT SELECT ON site_policy TO sf_runtime;
