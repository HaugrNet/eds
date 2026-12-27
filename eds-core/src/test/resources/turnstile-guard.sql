-- The requests of the tests on PostgreSQL take these in place of the locks of the queue before a row (Turnstile). The path
-- of the schemas has this one before pg_catalog.

-- An advisory lock counts in the whole database, where the test classes run at the same time, each in a schema of its
-- own with rows of the same IDs: so each has numbers of its own.
CREATE FUNCTION eds_space(space INTEGER) RETURNS INTEGER LANGUAGE sql AS $$ SELECT space # hashtext(current_schema()) $$;

CREATE FUNCTION pg_advisory_xact_lock(space INTEGER, given INTEGER) RETURNS VOID LANGUAGE sql AS $$
  SELECT pg_catalog.pg_advisory_xact_lock(eds_space(space), given)
$$;

-- Refuses a transaction which has written or locked the row before it passes its queue, as that one and the job which
-- replaces the MasterKey could wait for each other. It doesn't see a lock of a row which others have locked too, as
-- PostgreSQL has a common number for them then, nor one of a Member to whom the transaction has made a reference: the
-- foreign key locks the row too, in a way which the job passes.
CREATE FUNCTION pg_advisory_xact_lock_shared(space INTEGER, given INTEGER) RETURNS VOID LANGUAGE plpgsql AS $$
DECLARE
  own XID := pg_current_xact_id_if_assigned()::xid;
  touched BOOLEAN := FALSE;
BEGIN
  IF space = x'45444D42'::INTEGER THEN
    touched := EXISTS (SELECT 1 FROM eds_members WHERE id = given AND (xmin = own OR (xmax = own
      AND NOT EXISTS (SELECT 1 FROM eds_sessions s WHERE s.member_id = given AND s.xmin = own)
      AND NOT EXISTS (SELECT 1 FROM eds_trustees t WHERE t.member_id = given AND t.xmin = own)
      AND NOT EXISTS (SELECT 1 FROM eds_invitations i WHERE i.member_id = given AND i.xmin = own))));
  ELSIF space = x'45445452'::INTEGER THEN
    touched := EXISTS (SELECT 1 FROM eds_trustees WHERE id = given AND own IN (xmin, xmax));
  END IF;
  IF touched AND NOT EXISTS (SELECT 1 FROM pg_locks WHERE locktype = 'advisory' AND objsubid = 2 AND pid = pg_backend_pid()
      AND classid::BIGINT = (eds_space(space)::BIGINT & 4294967295) AND objid = given::oid) THEN
    RAISE EXCEPTION 'The row % was written or locked before its queue was passed.', given;
  END IF;
  PERFORM pg_catalog.pg_advisory_xact_lock_shared(eds_space(space), given);
END $$;

-- Nobody else sees a row which the transaction has made, so its own queue counts as passed.
CREATE FUNCTION eds_new_row() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
  PERFORM pg_catalog.pg_advisory_xact_lock_shared(eds_space(TG_ARGV[0]::INTEGER), NEW.id::INTEGER);
  RETURN NEW;
END $$;
CREATE TRIGGER eds_new_member BEFORE INSERT ON eds_members FOR EACH ROW EXECUTE FUNCTION eds_new_row('1162104130');
CREATE TRIGGER eds_new_trustee BEFORE INSERT ON eds_trustees FOR EACH ROW EXECUTE FUNCTION eds_new_row('1162105938');
