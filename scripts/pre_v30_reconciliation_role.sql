-- Run once as a PostgreSQL DBA before applying the V30 migration.
-- Credentials are managed externally; this script does not contain a password.
-- This role MUST NOT be a member of any existing privileged/application role.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'pms_recon') THEN
        CREATE ROLE pms_recon WITH LOGIN NOINHERIT;
    END IF;

    IF EXISTS (
        SELECT 1 FROM pg_auth_members m
        JOIN pg_roles member_role ON member_role.oid = m.member
        WHERE member_role.rolname = 'pms_recon'
    ) THEN
        RAISE EXCEPTION 'pms_recon must not have membership in any other database role';
    END IF;
END $$;

REVOKE ALL ON SCHEMA public FROM pms_recon;
GRANT USAGE ON SCHEMA public TO pms_recon;
-- Function EXECUTE is granted only by V30 after the function is created.
