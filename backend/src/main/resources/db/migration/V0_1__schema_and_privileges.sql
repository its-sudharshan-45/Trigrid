CREATE SCHEMA IF NOT EXISTS trigrid;

DO $$
DECLARE r text;
BEGIN
  FOREACH r IN ARRAY ARRAY['anon', 'authenticated'] LOOP
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = r) THEN
      EXECUTE format('REVOKE ALL ON SCHEMA trigrid FROM %I', r);
      EXECUTE format('ALTER DEFAULT PRIVILEGES IN SCHEMA trigrid REVOKE ALL ON TABLES FROM %I', r);
    END IF;
  END LOOP;
END $$;

